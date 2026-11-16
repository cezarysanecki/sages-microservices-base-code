# 12 — trzy osobne granice gwarancji

```bash
# Operator testowy, osobny terminal; tylko standardowy JDK:
java fixtures/BankStub.java 8083
# Broker i bazy:
docker compose up -d --wait order-db payment-db rabbitmq kafka
# Dwa kolejne terminale:
mvn -f order-service/pom.xml quarkus:dev
mvn -f payments-service/pom.xml quarkus:dev
```

Outbox publikuje orders-placed przez KafkaTransactions. Transactional.id to
orders-placed-${ORDER_INSTANCE_ID:local}: ustaw różne, stabilne ORDER_INSTANCE_ID
przy równoległym uruchamianiu replik. Producent jest idempotentny, a Payment
ma read_committed, brak auto-commit, throttled i fail dla błędnych rekordów.
KafkaTransactions serializuje publikacje tego producenta.

Processed_message ma message_id jako klucz główny. INSERT ON CONFLICT DO NOTHING
rozstrzyga także równoległe dostarczenia. W jednej transakcji zapisujemy inbox,
płatność WAITING i komendę operatora PENDING. Hash kanonicznych danych wykrywa
ponowne użycie messageId z inną kwotą/walutą. Nie ignorujemy konfliktu danych.

Worker wysyła HTTP poza transakcją bazy, ze stabilnym commandId jako
Idempotency-Key. Po odpowiedzi 200 osobna transakcja zapisuje SENT oraz zmienia
Payment na SUCCESS. Niepowodzenie pozostawia PENDING. Payload jest rekordem
z określoną kolejnością pól, więc zachowuje postać także po restarcie procesu.

BankStub to lokalny operator demonstracyjny: ten sam klucz i request zwracają
ten sam authorizationId bez kolejnego efektu; zmieniony request daje 409.
GET /authorizations/{commandId} pokazuje calls/effects. Stan stubu jest w pamięci;
restart operatora usuwa go. To fixture do sprawdzenia kontraktu idempotencji,
a nie obietnica trwałości zewnętrznego banku.

Testy:

- KafkaTransactionsTest zapisuje rekord na brokerze, czeka na metadata i abortuje
  transakcję; read_uncommitted widzi ABORTED i COMMITTED, read_committed tylko COMMITTED.
- ExactlyOncePaymentTest dostarcza ten sam UUID równolegle i ponownie: inbox,
  Payment i komenda operatora mają po jednym rekordzie; zmieniony payload jest odrzucany.
- Kontrolowane przerwanie workera po 200 pozostawia PENDING. Ponowne wykonanie
  używa tego samego klucza: operator pokazuje 2 wywołania, 1 efekt i ten sam wynik.
  Kolejna próba SENT nie wykonuje HTTP. Test uruchamia rzeczywisty proces BankStub.
- Test systemowy nadal uruchamia oba serwisy i operatora; przerwa Kafka trwa 6 s,
  aby objąć próbę publikacji, a potem sprawdza odzyskanie płatności.

Kafka nie obejmuje PostgreSQL ani HTTP. Okno confirm Kafka → marker outbox
pozostaje; inbox chroni lokalny efekt. Okno HTTP 200 → SENT również pozostaje;
chroni je kontrakt operatora. Bez respektowania klucza przez operatora potrzebne
jest uzgodnienie stanu lub kompensacja. Sam inbox nie zapewnia exactly-once HTTP.

Pełna kontrola: `bash scripts/verify.sh`. Testy Payment wyłączają automatyczny
worker i wywołują go deterministycznie; proces operatora nadal jest rzeczywisty.


gRPC z zadania 11 używa od tego etapu PaymentService.progress, bez simulate.
BankCommandStore.load zapisuje PROCESSING przed wywołaniem operatora;
sent zapisuje SUCCESS razem z SENT dopiero po potwierdzeniu odpowiedzi.
Po przerwaniu po odpowiedzi operatora płatność pozostaje PROCESSING,
a ponowienie z tym samym commandId nie powiela obciążenia konta.
PaymentProcessing odczytuje stan co 100 ms, pomija powtórzenia i kończy
po SUCCESS lub CANCELLED. Może pominąć krótko trwający stan pośredni.
Po 30 s zwraca DEADLINE_EXCEEDED, bez zmiany stanu płatności;
można odczytać HTTP lub ponownie zasubskrybować strumień.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `java fixtures/BankStub.java 8083`, Order i Payments; poczekaj na finalny status płatności.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
