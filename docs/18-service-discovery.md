# 18 — rejestracja i discovery w Consulu

```bash
docker compose --profile discovery up -d --wait consul order-db product-db kafka rabbitmq
mvn package -DskipTests
# Linux: wybierz adres hosta osiągalny dla Consula w Dockerze i klienta Order.
export ADVERTISED_HOST=$(hostname -I | awk '{print $1}')
SERVICE_REGISTRATION_ENABLED=true PRODUCT_INSTANCE_ID=product-1 java \
  -jar product-service/target/quarkus-app/quarkus-run.jar
# Po utworzeniu schematu, drugi terminal z tym samym ADVERTISED_HOST:
SERVICE_REGISTRATION_ENABLED=true PRODUCT_INSTANCE_ID=product-2 java \
  -Dquarkus.http.port=8086 -Dquarkus.hibernate-orm.schema-management.strategy=none \
  -jar product-service/target/quarkus-app/quarkus-run.jar
# Order, trzeci terminal:
SERVICE_REGISTRATION_ENABLED=true java -Dquarkus.profile=prod,discovery \
  -jar order-service/target/quarkus-app/quarkus-run.jar
curl --fail-with-body 'http://localhost:8500/v1/health/service/product-service?passing=true'
curl -i http://localhost:8080/catalog/products/1
```

Powtórz export ADVERTISED_HOST we wszystkich terminalach. Jeśli host ma kilka
interfejsów, podaj właściwy adres ręcznie. 127.0.0.1 w kontenerze Consula wskazuje
kontener, dlatego nie może być adresem usług na hoście. Quarkus nasłuchuje 0.0.0.0.
Registrar HTTP rejestruje port bieżącej instancji i pełny URL readiness; shutdown observer wyrejestrowuje usługę przed wyłączeniem CDI. Profile prod,discovery zachowują
bazową konfigurację prod i nadpisują URL ProductApi na stork://product-service.

Obie usługi mają health API i własny registrar HTTP Consula. Stork wykonuje discovery. Readiness zawiera kontrolę bazy,
więc żywy proces bez bazy nie jest oferowany jako gotowy. Consul odpytuje readiness
co sekundę; discovery odświeża katalog co sekundę i stosuje round-robin dla
zdrowych instancji. Zmiana rejestru nie usuwa natychmiast lokalnego cache discovery.
X-Product-Instance i odczyt /catalog/products/{id} pozwalają zobaczyć wybór klienta.

Rejestracja jest włączana SERVICE_REGISTRATION_ENABLED=true. Testy wcześniejszych
zadań używają bezpośrednich adresów i nie wymagają dodatkowego Consula.

ServiceDiscoveryIT uruchamia prawdziwy Consul, dwie repliki Product i Order,
dwa PostgreSQL oraz brokery. Potwierdza health registration i wybór obu replik.
Po SIGKILL pierwszego Product czeka na health critical i refresh, następnie
20 odczytów trafia do pozostałej repliki. Martwy wpis pozostaje w pełnym katalogu,
więc test dowodzi filtrowania przez health. Dowody: target/discovery-evidence.json,
consul.log oraz *-discovery.log w module system-tests.

Pełna kontrola: bash scripts/verify.sh.
[Konfiguracja rejestratora](https://quarkus.io/guides/stork-registration/).

Automatyczny registrar Stork w Quarkus 3.40.1 nadpisywał URL checku samą ścieżką
i powodował błąd CDI przy końcowym shutdown hooku. Z tego powodu nie używamy
stork-service-registration-consul; ConsulRegistration używa deklaratywnego ConsulAgentClient z timeoutami.
Odpowiedni fragment zadania 18 został poprawiony w książce.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom profil `discovery` z Consulem oraz usługi z `SERVICE_REGISTRATION_ENABLED=true`.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
