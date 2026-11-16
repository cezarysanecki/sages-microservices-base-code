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

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `order-db`, `rabbitmq` i `kafka`; sprawdź readiness Order oraz publikację zdarzenia.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
