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
