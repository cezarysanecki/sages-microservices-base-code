# 36 — OpenTelemetry: metryka, exemplar, trace i log

Uruchom stos logów z zadania 35 i `docker compose -f compose-telemetry.yml up -d`. Ustaw w usługach `OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4317`, `LOG_SOCKET_ENABLED=true` oraz `LOG_SOCKET_ENDPOINT=localhost:4560`. W Compose endpointy wskazują nazwy usług zamiast localhost. Każda replika musi otrzymać inne `SERVICE_INSTANCE_ID`.

Micrometer eksportuje przez OpenTelemetry do Collectora. Prometheus zbiera OpenMetrics z portu 8889, a Jaeger odbiera trace'y z Collectora. Reguły w `otel/rules.yml` uwzględniają jednostkę milisekund timera, przeliczają p95 na sekundy i traktują brak licznika błędów jako zero. `otel/rules-test.yml` sprawdza semantykę reguł przez promtool. Logi nadal przechodzą przez Fluent Bit do OpenSearch.

`TracedProductCache` wywoływany przez bean CDI tworzy span `product.cache.lookup`. Gateway przebudowuje żądanie JDK wewnątrz spana CLIENT i wstrzykuje jego bieżący kontekst W3C. Kopiowanie samego przychodzącego traceparent nie wystarczyłoby do prawidłowego powiązania następnego spana SERVER.

Gateway buduje się z `parentbased_traceidratio`, domyślnie ze współczynnikiem 1.0. Uruchom go z `-Dquarkus.otel.traces.sampler.arg=0.10`, aby porównać pełne metryki z 10% trace'ów. Order i Product dziedziczą decyzję przez `parentbased_always_on`. Rodzaj samplera jest ustalany podczas budowania, a współczynnik podczas uruchomienia.

`TelemetryIT` uruchamia rzeczywiste JVM Gateway, Order i Product. Sprawdza pełne relacje parent–child, wspólny trace ID, HTTP, JDBC i własny span, a następnie identyfikatory w logach trzech usług. Exemplar timera musi trafić do Prometheusa i wskazywać trace istniejący w Jaegerze. Próba 150 żądań wymaga 150 pomiarów metryki, części próbkowanych trace'ów oraz identycznego zestawu trace'ów w Gateway i Product.

Test zatrzymuje Collector na pełną minutę, mierzy sukcesy, p95, pamięć RSS trzech JVM i liczbę komunikatów eksportera. SDK ma kolejkę 512 spanów, batch 128 oraz timeout eksportu 1 s. Po uruchomieniu tego samego kontenera test wymaga nowego kompletnego trace'u. Dowody: `system-tests/target/telemetry/`.

`MetricsIT` sprawdza dwie rzeczywiste repliki Product przez Collector, odrębne etykiety instance, hit/miss, wyłączenie 404 z błędów technicznych, histogram oraz rzeczywiste przejście alertu FIRING → nieaktywny po naprawieniu cache.

Pełny zestaw wcześniejszych ćwiczeń i osobny wariant OIDC: `bash scripts/commit-stage.sh` przed commitem.
