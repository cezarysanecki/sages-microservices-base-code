# 01 — model zamówienia

Uruchomienie z katalogu repozytorium:

```bash
docker compose up -d --wait order-db
mvn -f order-service/pom.xml quarkus:dev
```

Żądania do portu 8080: `order-service/orders.http`. Testy: `bash scripts/verify.sh`.
Testy HTTP uruchamiają PostgreSQL 18.6 na losowym porcie przez Dev Services.
Schemat jest odtwarzany przy uruchomieniu: ustawienie warsztatowe usuwa dane.

Kwoty są liczbami całkowitymi w najmniejszej jednostce waluty, a rabat jest
`BigDecimal` o dwóch miejscach dziesiętnych. JSON zapisuje kwoty i rabat jako
tekst, również powyżej zakresu bezpiecznych liczb JavaScript. Rabat zaokrągla
łączną kwotę raz, według HALF_UP. Mieszanie PLN i USD oraz przepełnienia są
odrzucane przed zmianą agregatu. Ponowne dodanie produktu zastępuje pozycję.

Polityki wybierają najwyższy rabat: sezonowy 10% w grudniu 2026, duże zamówienie
PLN 10% od 100000 i 20% od 200000 groszy. Po zmianie pozycji są przeliczane.
Ręczny rabat działa do następnej zmiany pozycji. Usunięcie ostatniej pozycji
usuwa również rabat. Waluta USD nie podlega progom polityki PLN.

Granice kontekstów: Order posiada pozycje zamówienia i odwołuje się wyłącznie
przez identyfikatory do Customer i Product. Inventory jest osobnym kontekstem;
na tym etapie port `InventoryService` jest lokalnym adapterem demonstracyjnym.
Etapy komunikacji zastąpią go adapterem transportowym. Nie ma relacji JPA do
innego serwisu. Relacja `orders` → `order_items` jest wewnątrz agregatu.

Domena nie wymaga uruchomienia Quarkusa. `OrderDomainTest` sprawdza precyzję,
waluty, zaokrąglanie, atomowość odrzuconych operacji i polityki. `OrderHttpTest`
sprawdza zapis i odczyt przez HTTP, błędne wejście 400, brak zamówienia 404,
usuwanie osieroconych pozycji oraz fizyczne nazwy kolumn snake_case.
