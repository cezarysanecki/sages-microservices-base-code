# Rozwiązanie 34: Health Check API

Order rozdziela lokalny liveness, startup zakończony przez StartupEvent oraz automatyczne readiness datasource/messaging. Żaden lokalny check nie odpytuje usług zdalnych. Consul z zadania 18 rejestruje pełny adres /q/health/ready (interwał i timeout 1 s).

Uruchom root Compose oraz Order zgodnie z README, następnie odczytaj /q/health/started, /live i /ready. Polecenia docker compose stop order-db i start order-db wyłączają/włączają tę samą bazę, zachowując dane. Dla krótkiego eksperymentu użyj connectTimeout=1&socketTimeout=1 w ORDER_DB_URL oraz -Dquarkus.datasource.jdbc.acquisition-timeout=1s.

Weryfikacja: OrderProcessHealthCheckTest sprawdza lokalny stan fatal. HealthIT uruchamia realne PostgreSQL/Kafka/RabbitMQ/Consul oraz jar Order, zapisuje zamówienie, zatrzymuje i uruchamia tę samą bazę. Sprawdza readiness UP→DOWN→UP, lokalne live/startup stale UP, niezmieniony proces JVM i zachowane zamówienie. Sprawdza też passing=true w Consulu (1→0→1), a nie tylko treść odpowiedzi health. Dowody: system-tests/target/health/*.json, evidence.txt i log JVM.

Pełna weryfikacja: bash scripts/verify.sh. Tylko scenariusz infrastrukturalny: mvn -B -pl system-tests -Dit.test=HealthIT verify.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom root Compose i Order; sprawdź `/q/health/started`, `/live` oraz `/ready`.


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
