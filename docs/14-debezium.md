# 14 — CDC PostgreSQL przez Debezium

```bash
docker compose --profile cdc up -d --wait order-db kafka rabbitmq debezium
mvn -f order-service/pom.xml quarkus:dev
# Po utworzeniu tabel przez Order, w drugim terminalu:
bash scripts/register-cdc.sh
```

Connect działa na porcie 8085, ponieważ 8083 zajmuje BankStub z zadania 12.
PostgreSQL uruchamia logical WAL, cztery sloty i czterech senderów. import.sql
ustawia REPLICA IDENTITY FULL dla orders i order_items. Konfiguracja konektora
obejmuje obie tabele, pgoutput, snapshot initial i tekstowe wartości decimal.
Rejestracja PUT jest powtarzalna i zmienia konfigurację zapisaną w Kafka Connect.

Po zmianie Compose już uruchomiona baza musi dostać nową konfigurację startową;
`docker compose up` odtworzy jej kontener. Dane ćwiczeń nie są trwałym środowiskiem
produkcyjnym. Przy ponownym starcie aplikacji z istniejącym slotem używaj
`-Dquarkus.hibernate-orm.schema-management.strategy=none`, aby nie odtwarzać tabel.

```bash
curl --fail-with-body http://localhost:8085/connectors/order-cdc/status
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:19092 --topic orderdb.public.orders \
  --from-beginning --property print.key=true --property print.partition=true --property print.offset=true
```

Klucz identyfikuje wiersz. `op=r` oznacza odczyt snapshotu, `c` insert, `u` update,
`d` delete. `before` i `after` pokazują stan przed i po zatwierdzonej zmianie;
po delete przychodzi też tombstone z pustą wartością. FULL zapewnia pełny before.
Offset Kafki jest pozycją w konkretnej partycji, a source.lsn pozycją źródłowego
WAL. Offsety Connect i slot pozwalają wznowić czytanie; należy uwzględnić ponowne
odczyty przy awarii, a nie zakładać dokładnie jednej publikacji.

DebeziumIT uruchamia izolowane prawdziwe PostgreSQL, Kafka i Connect. Minimalny
fixture SQL wykorzystuje te same nazwy tabel i politykę identity co Order.
Test sprawdza snapshot, insert, update z pełnym before, delete i klucz/offset.
Rollback poprzedza zatwierdzony marker: przejście do markera dowodzi przeczytania
WAL za wycofaną zmianą; żaden odczytany rekord nie może zawierać jej wartości.
Pause, zmiana bazy i resume sprawdzają kontynuację bez ponownego snapshotu.
Dowody: system-tests/target/cdc-evidence.json i debezium.log.

Weryfikacja: `bash scripts/verify.sh`.
Opis formatu i wznowienia: [dokumentacja Debezium](https://debezium.io/documentation/reference/stable/connectors/postgresql.html).

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom profil `cdc` z `order-db`, `kafka`, `rabbitmq` i `debezium`; sprawdź status konektora.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
