# Rozwiązanie 34: Health Check API

Order rozdziela lokalny liveness, startup zakończony przez StartupEvent oraz automatyczne readiness datasource/messaging. Żaden lokalny check nie odpytuje usług zdalnych. Consul z zadania 18 rejestruje pełny adres /q/health/ready (interwał i timeout 1 s).

Uruchom root Compose oraz Order zgodnie z README, następnie odczytaj /q/health/started, /live i /ready. Polecenia docker compose stop order-db i start order-db wyłączają/włączają tę samą bazę, zachowując dane. Dla krótkiego eksperymentu użyj connectTimeout=1&socketTimeout=1 w ORDER_DB_URL oraz -Dquarkus.datasource.jdbc.acquisition-timeout=1s.

Weryfikacja: OrderProcessHealthCheckTest sprawdza lokalny stan fatal. HealthIT uruchamia realne PostgreSQL/Kafka/RabbitMQ/Consul oraz jar Order, zapisuje zamówienie, zatrzymuje i uruchamia tę samą bazę. Sprawdza readiness UP→DOWN→UP, lokalne live/startup stale UP, niezmieniony proces JVM i zachowane zamówienie. Sprawdza też passing=true w Consulu (1→0→1), a nie tylko treść odpowiedzi health. Dowody: system-tests/target/health/*.json, evidence.txt i log JVM.

Pełna weryfikacja: bash scripts/verify.sh. Tylko scenariusz infrastrukturalny: mvn -B -pl system-tests -Dit.test=HealthIT verify.
