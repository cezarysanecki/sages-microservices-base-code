# 23 — test scenariuszowy: dobór modelu i bazy NoSQL

Zadanie jest testem wielokrotnego wyboru. W każdym pytaniu punkt wymaga całego poprawnego zestawu, bez dodatkowych zaznaczeń. Wszystkie dziesięć scenariuszy pozostaje w książce; wynik i wyjaśnienia są dostępne po sprawdzeniu odpowiedzi.

## 1. Platforma e-commerce o wysokim natężeniu ruchu

Poprawne odpowiedzi: **A, C**.

Katalog i rezerwacja zapasu mają różne wymagania. Dokumenty pasują do zróżnicowanych ofert, ale poprawność rezerwacji wymaga jawnych gwarancji zapisu. Samo szardowanie ani replikacja nie zapobiegają utraconym aktualizacjom.

## 2. Platforma społecznościowa z dynamiczną treścią użytkowników

Poprawne odpowiedzi: **B, D**.

Elastyczny dokument nadal ma strukturę i kontrakt. Klucz partycji wynika z dostępu do danych; replikacja i szardowanie rozwiązują inne problemy. Analiza aktywności oraz rekomendacje wymagają dodatkowej logiki.

## 3. Zbieranie i przetwarzanie danych IoT

Poprawne odpowiedzi: **A, B, D**.

Przepływ urządzenie–czas jest punktem wyjścia dla modelu danych. Partycjonowanie i retencja ograniczają wzrost danych. Magazyn pomiarów nie jest kompletnym silnikiem analizy strumieniowej.

## 4. Silnik rekomendacji dla klientów

Poprawne odpowiedzi: **B, C**.

Graf odpowiada zapytaniom o relacje, ale wybór trzeba sprawdzić na rzeczywistych przejściach i rozmiarze danych. Reprezentacja relacji nie zastępuje algorytmu rekomendacji ani procesu aktualizacji.

## 5. System zarządzania treścią (CMS) dla portalu informacyjnego

Poprawne odpowiedzi: **A, C, D**.

Dokument artykułu, indeks wyszukiwania, historia wersji i pliki multimedialne mają różne role. Odtwarzalny indeks może opóźniać się względem źródła; sama baza dokumentowa nie zapewnia kompletnego audytu.

## 6. Aplikacja do analizy danych w czasie rzeczywistym

Poprawne odpowiedzi: **B, D**.

Magazyn wyników nie zastępuje procesora strumieniowego. Widoki i preagregacje mogą ograniczyć koszt odczytu, ale wymagają jawnych reguł aktualizacji, odtwarzania i dopuszczalnego opóźnienia.

## 7. Platforma zarządzania użytkownikami (Identity Management)

Poprawne odpowiedzi: **A, D**.

Wysoka dostępność i bezpieczeństwo nie wskazują automatycznie konkretnego modelu NoSQL. Ważne są m.in. atomowe niezmienniki kont oraz aktualność uprawnień; szyfrowanie magazynu nie zastępuje prawidłowej ochrony haseł i kontroli dostępu.

## 8. System rekomendacji filmów na platformie streamingowej

Poprawne odpowiedzi: **A, B, C**.

Opis obejmuje metadane, relacje i obliczanie rekomendacji. Mogą wymagać różnych modeli lub widoków; graf jest uzasadniony sposobem zapytań, a nie samą nazwą funkcji biznesowej.

## 9. System rezerwacji zasobów w czasie rzeczywistym

Poprawne odpowiedzi: **B, C**.

Schemat odczyt–sprawdzenie–zapis nie chroni przed wyścigiem. O poprawności decyduje atomowa kontrola dostępności oraz polityka działania podczas awarii, a nie samo określenie relacyjna lub NoSQL.

## 10. System zarządzania logami dla rozproszonej architektury mikroserwisów

Poprawne odpowiedzi: **A, C**.

OpenSearch odpowiada wyszukiwaniu, a Fluent Bit zbieraniu i buforowaniu. Indeks, schemat pól, korelacja oraz polityki retencji wymagają konfiguracji. Awaria collectora lub zapełnienie bufora może powodować utratę logów.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Nie dochodzi nowa infrastruktura; uruchom test scenariuszowy wyboru modelu.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
