# 33 — Zewnętrzna konfiguracja

Order ma startupową politykę disallowedCustomerId. Wartość 0 nie blokuje klienta, ujemna wartość powoduje błąd startu. Weryfikacja tokenu i wyprowadzenie customerId następują przed polityką; odmowa jest 403. Oba namespace zwykłych i event-sourced zamówień stosują tę samą regułę. GET /configuration/customer-policy wymaga ADMIN i pokazuje wartość stosowaną, obecną wartość źródła, nazwę, ordinal oraz requiresRestart. Dla default nie ma rzeczywistego źródła/ordinala.

Domyślnie oba rozszerzenia config-consul/config-jdbc 2.6.0 są wyłączone. Profil prod,config-consul czyta raw KV disallowedCustomerId z CONSUL_CONFIG_ADDR (localhost:8500); connection/read timeout1s. Profil prod,config-jdbc korzysta z CONFIG_DB_URL/USER/PASSWORD i tabeli configuration(configuration_key,configuration_value), cache=true. Konfiguracja musi istnieć przed startem. Domyślne hasła są wyłącznie laboratoryjne.

ConfigurationIT uruchamia prawdziwy PostgreSQL/Consul/Kafka/RabbitMQ i kolejne procesy Order bez zmiany schematu po pierwszym starcie. Sprawdza default0; plik101 z jawnym config_ordinal250; Consul202 ordinal270; brak przeładowania po KV303, zmianę po restarcie; env404 ordinal300; ujemny plik jako błąd startu. W czasie pauzy Consula działający proces stosuje zachowaną wartość303, nowy start przy wymaganym źródle kończy się błędem. Oba API odmawiają tworzenia dla zablokowanego klienta.

Wariant JDBC: źródło ma rzeczywisty ordinal400 i domyślnie cache. SQL505→606 nie zmienia go bez restartu. Przy cache=false źródło na żywo pokazuje707 po SQL, lecz wstrzyknięta polityka nadal stosuje606. Wyłączenie cache nie zmienia finalnego pola w już utworzonym beanie. Nie przyjmujemy uniwersalnej kolejności źródeł: JDBC400 jest ponad env300.

Quarkus zewnętrzny plik wskazany przez quarkus.config.locations dziedziczy ordinal źródła tego parametru. Plik ćwiczenia jawnie ustawia250, żeby uruchomienie przez -D nie podniosło go do400. Dla właściwości polityki wystarczy restart; zmiany parametrów ustalanych przez Quarkusa przy budowaniu mogą wymagać przebudowy.

Uruchomienie i pełne źródła konfiguracji są w zadaniu33. Test: mvn -B -pl system-tests -Dit.test=ConfigurationIT verify po zbudowaniu JAR-ów. Przed commitem pełne bash scripts/verify.sh. Dowody: system-tests/target/configuration/evidence.txt oraz logi każdego startu, w tym consul-unavailable-start.log i invalid-policy.log.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Sprawdź osobno profile `config-consul` i `config-jdbc`; brak konfiguracji ma jawnie blokować start.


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
