# 35 — agregacja logów: Fluent Bit, OpenSearch i Dashboards

Uruchom `docker compose -f compose-logs.yml up -d opensearch dashboards`, utwórz politykę ISM, template i początkowy indeks według instrukcji w książce, następnie uruchom Fluent Bit. Dla każdej aplikacji ustaw `LOG_SOCKET_ENABLED=true` i `LOG_SOCKET_ENDPOINT=localhost:4560`. Konsola zachowuje tekst, a socket wysyła JSON ECS z ograniczoną kolejką 512 wpisów i odrzucaniem przy przepełnieniu.

Filtr JAX-RS waliduje `X-Correlation-ID` i zastępuje niepoprawne wartości UUID. Gateway oraz klient REST Order przekazują ten sam identyfikator do następnej usługi. Wpisy HTTP zawierają metodę i status, bez treści żądania, tokenów i parametrów URL. Fluent Bit pozostawia tylko dozwolone pola przed wysłaniem do OpenSearch. MDC jest czyszczone po odpowiedzi.

`LoggingIT` uruchamia rzeczywiste JVM Gateway, Order i Product oraz OpenSearch i Fluent Bit. Sprawdza wspólny identyfikator w trzech usługach, niepoprawny nagłówek, allowlistę pól, mapping, aktywną politykę ISM, rollover aliasu i zapis data view w Dashboards. Następnie zatrzymuje kolektor przy 80 żądaniach, mierzy p95 i utratę logów oraz sprawdza powrót eksportu. Kolejny przypadek pauzuje OpenSearch, wymaga rzeczywistych retry i bufora plikowego, a po wznowieniu sprawdza wszystkie 20 wpisów.

Ostatnia próba wymusza przepełnienie bufora 1 MiB; raport rozróżnia wpisy przyjęte od odrzuconych przez wejście i czeka na zakończenie retry przed pomiarem utraty. Wyniki są zapisywane w `system-tests/target/logging/`. To pomiar ograniczonego bufora, a nie gwarancja dostarczenia wszystkich logów podczas dowolnie długiej awarii.

Pełna weryfikacja przed commitem: `bash scripts/commit-stage.sh`. Zestaw obejmuje wszystkie wcześniejsze ćwiczenia i osobny wariant OIDC z rzeczywistym Keycloakem.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `compose-logs.yml`; sprawdź OpenSearch oraz metryki Fluent Bit na porcie 2020.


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
