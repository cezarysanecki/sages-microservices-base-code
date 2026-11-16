# 05 — RabbitMQ

Uruchom broker i bazę, potem aplikację:

```bash
docker compose up -d --wait order-db rabbitmq
docker compose exec rabbitmq rabbitmqctl set_policy order-retry-limit \
  '^order-item-added$' '{"delivery-limit":3}' --priority 100 --apply-to quorum_queues
mvn -f order-service/pom.xml quarkus:dev
```

Dodanie pozycji publikuje OrderItemAdded z UUID i czasem. Exchange topic
`order-item-added`, routing key `item.added` i binding kolejki tej samej nazwy
trasują zdarzenie do Inventory. `publish-confirms=true` jest ustawione jawnie:
domyślnie SmallRye 4.37.0 nie czeka na publisher confirm. Publikacja ma limit
5 sekund i ograniczone bufory. Niedostępność brokera daje HTTP 503 i rollback
lokalnej zmiany zamówienia.

Kolejka główna i DLQ `order-item-added.dlq` są quorum. Produkt 999 jest odrzucany
bez ponowień; 2000 jest przyjmowany 4 razy (pierwsza próba + 3 retry), potem
trafia do DLQ. Używamy x-acquired-count; basic.nack w RabbitMQ 4.3 nie zwiększa
brokerowego delivery-count. Pozostałe produkty od 1000 są potwierdzane po logice
Inventory. Management UI: localhost:15672, guest/guest.

`RabbitMessagingTest` deklaruje dodatkową kolejkę bez konsumenta i sprawdza,
że rzeczywisty publisher aplikacji kończy publikację, podczas gdy wiadomość
nadal oczekuje w tej kolejce. Następnie osobno odbiera i potwierdza dostarczenie.
Sprawdza obie ścieżki DLQ i zatrzymuje kontener brokera na czas publikacji.

Ten etap zawiera celowy dual write. Po timeout broker może później przyjąć
wiadomość mimo rollback bazy: nie gwarantujemy atomowości. Etap 07 usuwa ten
problem przez outbox. Potwierdzenie brokera nie potwierdza efektu u konsumenta.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `order-db` i `rabbitmq`, ustaw politykę kolejki, a potem sprawdź readiness Order.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
