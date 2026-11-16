# 07 — Transactional Outbox

```bash
docker compose up -d --wait order-db payment-db rabbitmq kafka
mvn -f order-service/pom.xml quarkus:dev
# W drugim terminalu:
mvn -f payments-service/pom.xml quarkus:dev
```

Order: 8080, Payment: 8081. Dodaj zamówienie i pozycje z `order-service/orders.http`,
następnie POST /orders/{id}/place. GET http://localhost:8081/payments/order/{id}
zwraca utworzoną płatność ze statusem WAITING i dokładną kwotą tekstową.

Utworzenie zamówienia oraz jego złożenie zapisują zdarzenia do outbox_message
w tej samej lokalnej transakcji co agregat. Nie ma publikacji Kafka w tej
transakcji. Złożenie pustego zamówienia daje 400, nieistniejącego 404; powtórne
place nie tworzy kolejnego zdarzenia. MessageId powstaje raz i nie zmienia się
przy ponawianiu. Outbox używa kolumny text zamiast PostgreSQL large object.

Procesor co sekundę blokuje najwyżej 10 rekordów przez FOR UPDATE SKIP LOCKED,
publikuje z acks=all i oznacza PROCESSED dopiero po potwierdzeniu. Błąd zostawia
PENDING i ustawia ograniczony czas do następnej próby. Duplikat jest możliwy
po confirm, a przed commitem markera. Konsument Payment potwierdza wiadomość
po powrocie z osobnego, transakcyjnego serwisu zapisującego płatność. Unikalne
order_id i ponowne sprawdzenie istniejącego efektu chronią prosty przepływ;
pełny inbox rozwijamy w etapie 12. Nie ma transakcji rozproszonej Kafka + DB.

Test pełnego systemu uruchamia dwa zbudowane JAR-y, dwie niezależne bazy,
RabbitMQ i Kafka na losowych portach. Sprawdza płatność, zatrzymuje Kafka,
tworzy i składa kolejne zamówienie, potwierdza PENDING i brak płatności,
wznawia Kafka i sprawdza pojedynczy efekt. Osobny test rollbacku sprawdza,
że znikają zarówno zamówienie, jak i jego outbox; test Payment kontroluje ack
po commicie i nack błędnego wejścia.

Uruchom cały zestaw przez `bash scripts/verify.sh` (Maven verify, również testy
Failsafe). `mvn test` nie uruchamia testów dwóch zbudowanych aplikacji.
Logi aplikacji testu systemowego: `system-tests/target/order-service.log` oraz
`system-tests/target/payments-service.log`.

Domyślny schemat warsztatowy nadal odtwarza dane. Przy restarcie z zachowaniem
istniejącego schematu użyj `-Dquarkus.hibernate-orm.schema-management.strategy=none`.
Nie zmieniaj branchy z aktywnymi serwisami. Dla powtórki ćwiczenia użyj świeżych
baz. Rekordy PROCESSED pozostawiamy do inspekcji; docelowo wymagają retencji.
RabbitMQ z etapu 05 nadal demonstruje oddzielny dual write pozycji — ten etap
naprawia transakcję związaną ze zdarzeniami Kafka i złożeniem zamówienia.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `order-db`, `payment-db`, `rabbitmq` i `kafka`; sprawdź przepływ Order → Payments.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
