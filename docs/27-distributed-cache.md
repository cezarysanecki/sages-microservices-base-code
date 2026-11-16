# 27 — Hazelcast, wspólna cena i cache stampede

Trzy zewnętrzne węzły Hazelcast 5.7.0, backup-count=1, większość minimum 2 dla
odczytów i zapisów. Order i Product są klientami, nie członkami klastra. Nie
przechowują encji JPA ani wspólnych klas domenowych: map<Long,String> zapisuje
JSON productId/value/currency, kwota jest dokładnym tekstem, waluta PLN/USD.
TTL jest od zapisu i domyślnie 60 s. Trafienie nie przedłuża życia wpisu.

```bash
docker compose --profile hazelcast up -d hz-1 hz-2 hz-3
# Poczekaj, aż logi pokażą Members {size:3}.
# Uruchom bazy i brokery, ustaw JWT_PUBLIC_KEY jak w 26 i zbuduj projekt.
HAZELCAST_ENABLED=true java -jar product-service/target/quarkus-app/quarkus-run.jar
HAZELCAST_ENABLED=true java -jar order-service/target/quarkus-app/quarkus-run.jar
# Druga replika Order po utworzeniu bazy, bez ponownego drop-and-create:
HAZELCAST_ENABLED=true java -Dquarkus.http.port=8087 \
  -Dquarkus.hibernate-orm.schema-management.strategy=none \
  -jar order-service/target/quarkus-app/quarkus-run.jar
curl -i -H "Authorization: Bearer $TOKEN_ALICE" http://localhost:8080/orders/price-preview/1
curl -i -H "Authorization: Bearer $TOKEN_ALICE" http://localhost:8087/orders/price-preview/1
curl -i -H "Authorization: Bearer $TOKEN_ADMIN" http://localhost:8080/distributed-cache/stats
curl -i -H "Authorization: Bearer $TOKEN_ADMIN" http://localhost:8082/distributed-cache/stats
```

HAZELCAST_ADDRESSES i HAZELCAST_CLUSTER nadpisują domyślne adresy i nazwę.
smartRouting=false obsługuje trzy różne porty mapowane z Dockera na host.
Inicjalizacja klienta jest leniwa z limitem połączenia 3 s. Operacje mają timeout
750 ms, wewnętrzny limit retry 1 s i najwyżej 128 pending invocations. Błąd cache
przy włączonym wariancie daje 503/Retry-After=1. Nie udajemy cache miss ani 404;
nie wywołujemy wówczas źródła. Domyślnie Hazelcast jest wyłączony, więc wcześniejsze
zadania i testy nie wymagają klastra. Brak rzeczywistego produktu daje 404.

GET /products/{id}/price w Product czyta cache, potem lokalne dane i zapisuje
wąski kontrakt. GET /orders/price-preview/{id} robi to samo z HTTP Product jako
źródłem. POST /orders/{id}/catalog-items przyjmuje productId oraz quantity.value;
cena i waluta pochodzą z katalogu. HTTP/cache są przed transakcją lokalnej komendy.
Dotychczasowe POST items nadal służy testom samego modelu domenowego.

PUT /products/{id} unieważnia wpis przez callback dopiero po udanym commicie.
Nieudana walidacja/rollback nie zmienia cache. Awaria invalidacji po commicie
jest logowana i nie pozoruje rollbacku bazy. Nadal istnieje wyścig z wcześniej
rozpoczętym odczytem miss, więc TTL pozostaje zabezpieczeniem. Trwały outbox/CDC
invalidacji jest dalszym wariantem produkcyjnym. /distributed-cache/clear
wymaga ADMIN i jest dostępne tylko po ustawieniu clear-enabled (domyślnie dev).
Nie implementowano single-flight ani rozproszonej blokady.

HazelcastIT uruchamia 3 rzeczywiste kontenery HZ, Product, 2 procesy Order,
2 PG i brokery. Przed pomiarem nawiązuje połączenia obu klientów, potem używa
150 ms kontrolowanego opóźnienia źródła, aby pokazać stampede. Przykładowe
rzeczywiste wyniki z 8 października 2026: zimny klucz 20 HTTP/20 DB, p95 246 ms;
ciepły klucz 0/0, p95 7.8 ms. Wynik nie jest uniwersalnym benchmarkiem.
Test sprawdza USD i >2^53, dwie repliki, catalog-items, invalidację po commicie,
niepoprawny PUT bez zmiany, TTL bez invalidacji, 100 wpisów po utracie węzła
oraz 503 w ~755 ms po utracie większości. Dowód target/hazelcast/evidence.json
w system-tests. W teście TTL ma 2 s; konfiguracja ręczna 60 s.

[Hazelcast client timeouts](https://docs.hazelcast.com/hazelcast/5.7/fault-tolerance/timeouts),
[split-brain protection](https://docs.hazelcast.com/hazelcast/5.5/network-partitioning/split-brain-protection).

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom profil `hazelcast` i usługi z `HAZELCAST_ENABLED=true`.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.


Nie uruchamiaj tego etapu na JDK 26. Apache Spark używany od etapu 25 odwołuje
się do `jdk.internal.ref.Cleaner`; na tej maszynie poprawnie działa JDK 25.


Przed ręcznym uruchomieniem usług wygeneruj klucze opisane w etapie 26 i przekaż
każdemu procesowi absolutne `JWT_PUBLIC_KEY=file:/.../.local/secrets/public_key.pem`.
Bez klucza proces wystartuje, ale endpointy health zwrócą HTTP 500 przy
inicjalizacji weryfikatora JWT.
