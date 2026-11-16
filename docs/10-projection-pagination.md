# 10 — projekcja i paginacja Product

```bash
docker compose up -d --wait product-db
mvn -f product-service/pom.xml quarkus:dev
```

Port 8082, baza 5435, zapytania w product-service/products.http. Domyślnie
Datafaker tworzy 9999 produktów ze stałym ziarnem; products.seed.count pozwala
zmienić liczbę. Loader nie dopisuje danych, jeśli tabela ma już rekordy.
Model Active Record ma jawne mapowanie snake_case, również category_name/group.

GET /products: page od 0, size od 1 do 100 (domyślnie 10). Nieprawidłowe granice
lub przepełnienie offsetu dają 400. Sortowanie id stabilizuje strony. Fields
przyjmuje powtarzane parametry lub listę po przecinku. Whitelist: id, name,
description, price, currency, category. Nie dopuszczamy nazw pól przekazywanych
bezpośrednio do SQL. Bez fields zwracamy komplet pól; price jest tekstową kwotą
w najmniejszej jednostce waluty.

Odpowiedź zawiera items, page, size, totalElements, totalPages, first, last,
next i previous. Linki zachowują projekcję oraz size. Pusta strona poza końcem
zbioru ma items=[]; nie udaje błędu bazy. GET /products/{id} zwraca jeden produkt
lub 404. OpenAPI jest na /openapi.

Testy z rzeczywistym PostgreSQL używają 25 produktów. Sprawdzają strony 0/1/2/3,
projekcję bez zbędnych pól, linki, porządek, pojedynczy rekord, błędne pola,
granice parametrów i fizyczne nazwy kolumn.

`bash scripts/verify.sh` sprawdza wszystkie dotychczasowe rozwiązania.
Opcjonalnego przykładu kursora przechowywanego w pamięci Resource nie wdrażamy:
byłby zależny od instancji i restartu. Przy dużym zmiennym katalogu kolejnym
krokiem jest stateless keyset pagination z warunkiem id > ostatnieId;
stronicowanie offsetowe wymaga kosztownego pomijania rekordów przy wysokim page.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `product-db`, następnie Product i jego readiness.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
