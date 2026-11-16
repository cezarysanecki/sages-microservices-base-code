# 25 — Snapshot JDBC i raporty Parquet w gatewayu

Spark 4.2.0 działa w procesie istniejącego gatewaya na JDK 25, w local[2].
Netty BOM 4.2.13 i Scala 2.13.18 są przypięte przed BOM Quarkusa: domyślne
wersje Quarkusa powodowały NoClassDefFoundError i NoSuchMethodError.
Wykluczono dodatkowy binding SLF4J; logi obsługuje Quarkus.

```bash
docker compose up -d --wait order-db payment-db product-db kafka rabbitmq
mvn package -DskipTests
# Uruchom Order, Payments i Product zgodnie z poprzednimi etapami.
# Snapshot czyta JDBC bezpośrednio, nie wymaga discovery ani działających API.
java -Dquarkus.profile=prod,reporting -jar api-gateway/target/quarkus-app/quarkus-run.jar
curl --fail-with-body -X POST http://localhost:8078/reports/snapshot
curl --fail-with-body http://localhost:8078/reports/product-order-payment
curl --fail-with-body -X POST http://localhost:8078/reports/parquet/compare
```

Jeśli zachowujesz istniejącą bazę Order, wykonaj raz definicję widoku
reporting_order_line z końca order-service/src/main/resources/import.sql.
Nie uruchamiaj wtedy drop-and-create: dodaj schema-management.strategy=none.
URL-e trzech baz i poświadczenia są w konfiguracji reporting.*.
W środowisku innym niż lokalne laboratorium użyj użytkowników wyłącznie SELECT.

Checkpoint odcina zależność od JDBC, cache przyspiesza odczyt, a unikalne nazwy
widoków zapobiegają częściowej podmianie. Nowy snapshot publikujemy dopiero po
materializacji wszystkich czterech odczytów i analizie schematu raportu.
Nie zapewnia to wspólnej transakcji między trzema bazami. Nie ma CDC ani streamingu.
Raport zachowuje timestamp, kwoty tekstowe i walutę, z jawnym ograniczeniem 1000
wierszy/truncated. Odświeżenie ma ograniczone timeouty JDBC; błąd daje 503
bez zastąpienia poprzedniego snapshotu. Spark startuje dopiero przy użyciu raportu.

ParquetComparison eksportuje dwa niezmienne katalogi UUID/Snappy. Grupuje
historyczne ceny pozycji według produktu i waluty, używa DECIMAL(38,0), porównuje
dokładne wyniki. Bez cache wyników plikowych wykonuje trzy rundy rozgrzewki i
pięć naprzemiennych pomiarów collectAsList. Zwraca koszt eksportu/preagregacji,
mediany, wiersze i bajty plików; explain pokazuje oba plany. Bajty plików nie są
metryką rzeczywistego I/O. Spark UI jest domyślnie na 4040. Po zakończeniu i
zatrzymaniu gatewaya można usunąć target/reporting-snapshots z checkpointami.

ReportingTest korzysta z trzech rzeczywistych PostgreSQL. Sprawdza dokładną
kwotę >2^53, zmianę dopiero po refresh, odczyt po Docker pause wszystkich baz,
nieudane odświeżenie i zachowanie starego snapshotu oraz eksport bez JDBC.
Następnie tworzy 100000 pozycji; razem 100003 wiersze dają 200 grup PLN/USD.
Suma produktu przekracza Long.MAX_VALUE i zachowuje dokładność. Dowód:
api-gateway/target/reporting-evidence/parquet-comparison.json.
Nie wymuszamy przyspieszenia niezależnego od danych i maszyny.

[Wersje JDK wspierane przez Spark](https://spark.apache.org/docs/4.2.0/index.html),
[zgodność i zarządzanie Netty BOM](https://github.com/netty/netty/wiki/Netty-4.2-Migration-Guide).

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom trzy bazy, Kafka i RabbitMQ, a Gateway z profilem `prod,reporting`.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.


Nie uruchamiaj tego etapu na JDK 26. Apache Spark używany od etapu 25 odwołuje
się do `jdk.internal.ref.Cleaner`; na tej maszynie poprawnie działa JDK 25.
