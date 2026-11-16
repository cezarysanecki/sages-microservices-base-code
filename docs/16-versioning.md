# 16 — dwie wersje API Product

GET /v1/products/{id} zachowuje reprezentację wcześniejszego GET /products/{id}:
price to tekst z najmniejszymi jednostkami, currency jest osobnym polem.
GET /v2/products/{id} zastępuje oba pola obiektem money(amount, currency).
V1 i V2 mają osobne zasoby i mappery, jeden FindProduct i ten sam rekord w bazie.
DTO powstaje w transakcji; encja nie opuszcza warstwy aplikacyjnej.

Filtr name binding obejmuje tylko v1. Clock.systemUTC steruje datami z konfiguracji.
Od deprecated-at pojawiają się Deprecation jako Structured Field date, Sunset jako
HTTP date oraz dwa linki. Dokładnie od sunset-at v1 zwraca 410 problem details;
v2 pozostaje dostępne. Legacy /products z zadania 10/13 nadal działa dla ćwiczeń.

ApiVersioningTest wstrzykuje alternatywny zegar i bez czekania sprawdza wszystkie
trzy okresy, w tym granicę sunset. Test konsumenta kontroluje sześć pól v1 i
odrzuca reprezentację pozbawioną price. Sprawdzamy też 404 i brak nagłówków
wycofania w v2. Pełna kontrola: bash scripts/verify.sh.

Uruchomienie: docker compose up -d --wait product-db, następnie
mvn -f product-service/pom.xml quarkus:dev. Przykłady: product-service/products.http.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `product-db` i Product; sprawdź endpointy wersji API.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
