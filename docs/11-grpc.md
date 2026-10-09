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
