# 20 — kompozycja zamówień i produktów

Uruchom bazy, Consula, Order i Product jak w 18 oraz gateway jak w 19.

```bash
curl -i http://localhost:8078/order-details/1
```

Order udostępnia GET /orders/customer/{id}, inicjalizując pozycje w transakcji
przed mapowaniem do DTO. Cena i rabat pozostają tekstowe i dokładne.
CompositionService korzysta z własnych typów transportowych, bez zależności
Maven do modelu Order/Product. Te DTO nadal wymagają zgodnego kontraktu HTTP;
Map ani brak klasy DTO nie usunęłyby tego wymagania.

Kompozycja najpierw pobiera zamówienia, następnie równolegle uzupełnia produkty.
Limit wynosi cztery wywołania Product jednocześnie dla całej instancji gatewaya,
100 zamówień i 100 różnych produktów na żądanie. Powtarzające się productId
jest pobierane raz w ramach tego żądania. Deadline całej kompozycji wynosi
1500 ms, obejmuje discovery, kolejkę semaphore i pobranie body. Pozostałe
futures są anulowane; permit wraca w finally.

Awaria Order uniemożliwia odpowiedź (503 lub 504). Awaria Product daje HTTP200,
partial=true i status UNAVAILABLE przy danej pozycji, pozostawiając dane
zamówienia. Brak produktu daje NOT_FOUND. Cena nie jest zastępowana zerem.
Odpowiedź odróżnia historyczną cenę pozycji od aktualnej ceny katalogowej.

CompositionTest sprawdza deduplikację, dokładną cenę większą od 2^53,
rzeczywiste równoległe HTTP z maksymalnie czterema aktywnymi wywołaniami,
częściową odpowiedź i deadline. OrderHttpTest sprawdza odczyt po klientach
z prawdziwego PostgreSQL, pełne pozycje i izolację customerId.

DTO kompozycji mają osobne pliki. CompositionMapper odpowiada za odczyt JSON i mapowanie odpowiedzi. CompositionService koordynuje wywołania i wspólny deadline. Konstruktory wstrzykujące wyłącznie zależności korzystają z Lomboka @RequiredArgsConstructor(onConstructor_ = @Inject); procesor adnotacji jest jawnie skonfigurowany także w gatewayu.
