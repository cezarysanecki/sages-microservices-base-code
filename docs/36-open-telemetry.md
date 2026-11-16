# 36 — OpenTelemetry: metryka, exemplar, trace i log

Uruchom stos logów z zadania 35 i `docker compose -f compose-telemetry.yml up -d`. Ustaw w usługach `OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4317`, `LOG_SOCKET_ENABLED=true` oraz `LOG_SOCKET_ENDPOINT=localhost:4560`. W Compose endpointy wskazują nazwy usług zamiast localhost. Każda replika musi otrzymać inne `SERVICE_INSTANCE_ID`.

Micrometer eksportuje przez OpenTelemetry do Collectora. Prometheus zbiera OpenMetrics z portu 8889, a Jaeger odbiera trace'y z Collectora. Reguły w `otel/rules.yml` uwzględniają jednostkę milisekund timera, przeliczają p95 na sekundy i traktują brak licznika błędów jako zero. `otel/rules-test.yml` sprawdza semantykę reguł przez promtool. Logi nadal przechodzą przez Fluent Bit do OpenSearch.

`TracedProductCache` wywoływany przez bean CDI tworzy span `product.cache.lookup`. Gateway przebudowuje żądanie JDK wewnątrz spana CLIENT i wstrzykuje jego bieżący kontekst W3C. Kopiowanie samego przychodzącego traceparent nie wystarczyłoby do prawidłowego powiązania następnego spana SERVER.

Gateway buduje się z `parentbased_traceidratio`, domyślnie ze współczynnikiem 1.0. Uruchom go z `-Dquarkus.otel.traces.sampler.arg=0.10`, aby porównać pełne metryki z 10% trace'ów. Order i Product dziedziczą decyzję przez `parentbased_always_on`. Rodzaj samplera jest ustalany podczas budowania, a współczynnik podczas uruchomienia.

`TelemetryIT` uruchamia rzeczywiste JVM Gateway, Order i Product. Sprawdza pełne relacje parent–child, wspólny trace ID, HTTP, JDBC i własny span, a następnie identyfikatory w logach trzech usług. Exemplar timera musi trafić do Prometheusa i wskazywać trace istniejący w Jaegerze. Próba 150 żądań wymaga 150 pomiarów metryki, części próbkowanych trace'ów oraz identycznego zestawu trace'ów w Gateway i Product.

Test zatrzymuje Collector na pełną minutę, mierzy sukcesy, p95, pamięć RSS trzech JVM i liczbę komunikatów eksportera. SDK ma kolejkę 512 spanów, batch 128 oraz timeout eksportu 1 s. Po uruchomieniu tego samego kontenera test wymaga nowego kompletnego trace'u. Dowody: `system-tests/target/telemetry/`.

`MetricsIT` sprawdza dwie rzeczywiste repliki Product przez Collector, odrębne etykiety instance, hit/miss, wyłączenie 404 z błędów technicznych, histogram oraz rzeczywiste przejście alertu FIRING → nieaktywny po naprawieniu cache.

Pełny zestaw wcześniejszych ćwiczeń i osobny wariant OIDC: `bash scripts/commit-stage.sh` przed commitem.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom stos logów i `compose-telemetry.yml`; sprawdź Collector 13133, Jaeger 16686 i Prometheus 9091.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.


Nie uruchamiaj tego etapu na JDK 26. Apache Spark używany od etapu 25 odwołuje
się do `jdk.internal.ref.Cleaner`; na tej maszynie poprawnie działa JDK 25.


Przed ręcznym uruchomieniem usług wygeneruj klucze opisane w etapie 26 i przekaż
każdemu procesowi absolutne `JWT_PUBLIC_KEY=file:/.../.local/secrets/public_key.pem`.
Bez klucza proces wystartuje, ale endpointy health zwrócą HTTP 500 przy
inicjalizacji weryfikatora JWT.


Podman sam dodaje aliasy `host.docker.internal` i `host.containers.internal`.
Nie używaj dockerowego mapowania `host.docker.internal:host-gateway`, którego
serwer Podman 5.5 nie potrafi utworzyć.


`TelemetryIT` mierzy RSS przez Linuxowe `/proc/<pid>/status`. Na macOS stos
telemetryczny i aplikacje można uruchomić, ale pełny test należy wykonać w
środowisku Linux albo zastąpić ten pomiar implementacją przenośną.
