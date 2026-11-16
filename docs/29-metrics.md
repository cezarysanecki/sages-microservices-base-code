Podstawowe ćwiczenie używa adnotacji @Counted i @Timed oraz jednej instancji Product. Implementacja referencyjna zawiera także opcjonalne metryki hit/miss, źródeł i wyników biznesowych. Dodatkowe procesy w MetricsIT są izolowaną kontrolą regresji agregacji; nie są wymagane do wykonania zadania.

# 29 — Metryki przepływu Product i SLI

`GET /products/{id}/price` mierzy rzeczywisty odczyt Hazelcast/Postgres. `ProductLookupMetrics` rejestruje skończony zestaw counterów hit/miss oraz success/not_found/error. `products.lookup.duration` mierzy raz całą operację, także gdy kończy się wyjątkiem; `products.source.duration{source=cache|database}` diagnozuje źródła. Dodatkowe adnotacje CDI mają osobne nazwy. Timer całej operacji ma histogram. Żaden tag nie zawiera ID klienta/produktu ani URL.

Z katalogu głównego:

```bash
docker compose --profile metrics up -d prometheus
curl -fsS http://localhost:8082/q/metrics
bash scripts/checks/29-prometheus.sh
```

Prometheus w ręcznym ćwiczeniu pobiera jedną instancję Product na 8082. Uruchom ją zgodnie z zadaniem 29; przy restartach używaj schema-management.strategy=none.

Recording rules liczą dostępność i p95 w oknie pięciu minut. `404` nie jest błędem technicznym. Agregujemy histogramy po `le`, a nie percentile replik. Alerty: dostępność <99% albo p95 >500 ms przez minutę. `promtool` kontroluje dokładnie te reguły: minutowy hold, FIRING i ustąpienie awarii, same 404 bez alarmu, agregację dwóch histogramów oraz alert opóźnienia.

`MetricsIT` uruchamia dwa rzeczywiste procesy Product, Postgres, izolowany węzeł Hazelcasta i Prometheus. Weryfikuje liczby hit/miss/outcome/duration, brak tagów z ID, deklaratywny licznik oraz dwa zdrowe targety. Uszkadza kontrolowanie dane cache (503), obserwuje prawdziwy stan FIRING przez API Prometheusa, przywraca poprawne dane i obserwuje ustąpienie. Test integracyjny używa okna 20 s i hold 3 s; nie zastępuje testu niezmienionych reguł pięciominutowych. Pliki `system-tests/target/metrics/`: surowe serie obu replik, `firing.json`, `resolved.json`, `availability.json` i `evidence.txt`.

W ręcznym eksperymencie z książki awarię można wywołać utratą większości klastra z etapu 27. Naprawa zależności nie usuwa wcześniejszych błędów z pięciominutowego okna od razu. Stub Order z etapu 17 nie wpływa sam z siebie na mierzoną operację wewnątrz Product.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom profil `metrics`, Product i sprawdź Prometheusa pod `http://localhost:9090/-/ready`.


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
