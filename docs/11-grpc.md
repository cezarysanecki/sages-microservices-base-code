# 11 — płatność i strumień gRPC

Złóż zamówienie i poczekaj na rejestrację płatności przez konsumenta Kafka.
POST /payments w Order uruchamia przetwarzanie istniejącej płatności.
Kwota i waluta żądania muszą zgadzać się z zapisanym rekordem.
PaymentProcessing wywołuje osobne transakcje PaymentService.simulate
na worker pool. Zapisuje PROCESSING i symulowany SUCCESS, a gRPC emituje
stan dopiero po zatwierdzeniu transakcji. GET Payments /payments/order/{id}
odczytuje ten sam stan. Powtórne wywołanie zakończonej płatności zwraca SUCCESS.
Nieznana płatność daje NOT_FOUND, konflikt danych FAILED_PRECONDITION,
a niepoprawny format INVALID_ARGUMENT. requestId oznacza wywołanie,
orderId — zamówienie. Identyfikatory i kwoty int64 zachowują pełną precyzję.

Od zadania 12 zastępujemy symulację obserwacją stanu zapisywanego
przez BankWorker. Strumień nie potwierdza samodzielnie obciążenia konta.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom Order i Payments jak w etapie 07; sprawdź wywołanie gRPC.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
