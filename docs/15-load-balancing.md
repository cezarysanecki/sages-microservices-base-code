# 15 — load balancing partycji Kafka

```bash
docker compose up -d --wait kafka payment-db
# Topic ma być nowy: istniejącemu nie można zmniejszyć liczby partycji.
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:19092 --create --if-not-exists \
  --topic orders-placed --partitions 2 --replication-factor 1
mvn -f payments-service/pom.xml package -DskipTests
BANK_ENABLED=false PAYMENT_INSTANCE_ID=payment-1 java -jar payments-service/target/quarkus-app/quarkus-run.jar
# Po starcie pierwszej aplikacji, w drugim terminalu; wspólna baza, bez jej odtwarzania:
BANK_ENABLED=false PAYMENT_INSTANCE_ID=payment-2 java \
  -Dquarkus.http.port=8084 -Dquarkus.hibernate-orm.schema-management.strategy=none \
  -jar payments-service/target/quarkus-app/quarkus-run.jar
```

Pierwszy start tworzy schemat bazy. Druga i kolejne repliki muszą mieć strategy=none;
nie wolno odtwarzać wspólnej bazy przy starcie każdej repliki.
Producent z zadania 12 już przesyła orderId jako klucz tekstowy. Zachowujemy
StringSerializer/StringDeserializer po obu stronach, zamiast zmieniać format klucza
istniejącego topica. Hash klucza wybiera partycję; jej właściciela przydziela grupa.

Log konsumenta pokazuje instance, key, partition, offset i messageId po commicie
Payment. GET /diagnostics/kafka udostępnia ostatnie 100 odczytów dla warsztatu.
Przy trzech instancjach i dwóch partycjach jedna pozostaje bez przydziału.
Zatrzymanie właściciela przenosi partycję po rebalansie, a przypisanie klucza do
partycji pozostaje takie samo. Zwiększenie liczby partycji może zmienić przypisanie.

KafkaLoadBalancingIT uruchamia prawdziwe trzy procesy Payment z jedną bazą
PostgreSQL i Kafka. Wysyła po trzy rekordy dla 20 kluczy, sprawdza przydział dwóch
partycji, jednego bezczynnego członka oraz przejęcie partycji po zakończeniu
procesu jej właściciela. W bazie pozostaje jedna płatność dla każdego zamówienia.
Bank worker jest wyłączony: test mierzy konsumpcję, nie obciążenie operatora.
Dowody: system-tests/target/partition-evidence.json i payment-*-balance.log.

Pełna kontrola: `bash scripts/verify.sh`.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom Kafka, `payment-db` i dwie instancje Payments z różnymi `PAYMENT_INSTANCE_ID`.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
