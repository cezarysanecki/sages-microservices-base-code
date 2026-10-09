# 06 — zdarzenia Kafka

```bash
docker compose up -d --wait order-db rabbitmq kafka
mvn -f order-service/pom.xml quarkus:dev
```

POST /orders emituje OrderCreatedEvent do `orders`: eventId UUID, schemaVersion=1,
orderId, customerId, occurredAt. Kontrakt nie zawiera encji JPA. Kluczem rekordu
jest orderId. Inventory i Billing mają osobne kanały i group.id, więc każde
otrzymuje kopię tego samego rekordu. Receipt log pokazuje kontekst oraz eventId.
W tym ćwiczeniu oba adaptery są w aplikacji Order, zgodnie z modelem agregatów
z instrukcji; konfigurację grup można przenieść do osobnych procesów.

`KafkaEventsTest` tworzy zamówienie przez HTTP, sprawdza odbiór przez obie grupy,
a następnie dwa razy uruchamia nowe grupy `earliest` i znajduje identyczny eventId.
Test używa Apache Kafka 4.3.1, topicu z trzema partycjami i losowego portu.
Standardowa retencja czasowa brokera to 7 dni, nie nieskończony dziennik;
ack konsumenta nie usuwa rekordu. Retencję można ustawić per topic.

Etap nadal demonstruje dual write. Potwierdzenie Kafka i commit PostgreSQL
są niezależne; awaria między nimi może zostawić rekord bez zamówienia.
Następny branch zapisuje zamiast tego outbox w tej samej transakcji co agregat.
