# Rezyliencja z serwerem ProductStub w Javie

Pełne pliki i scenariusze znajdują się w książce w zadaniu 17.
Stub uruchamia się bez zewnętrznego frameworka:

```bash
docker compose up -d --wait order-db kafka rabbitmq
java fixtures/ProductStub.java 9091
```

W osobnym terminalu: `PRODUCT_API_URL=http://localhost:9091 mvn -f order-service/pom.xml quarkus:dev`.
Produkty: 1001 → 200, 1997 → 503, 1998 → 1500 ms opóźnienia, 1999 → zamknięcie połączenia, pozostałe → 404.
`GET /__admin/requests` udostępnia dziennik, `POST /__admin/reset` resetuje stan,
a `POST /__admin/delay?ms=300` opóźnia poprawną odpowiedź dla testu half-open.
Testy używają ProductStubTestResource i automatycznie wybierają wolny port.
