# 22 — konflikty aktualizacji rabatu

Order ma pole @Version. Komenda increaseDiscountBy dodaje dodatnie punkty
procentowe do istniejącego rabatu, walidując skalę i zakres przed zmianą.
Fixture zawiera pozycję, bo puste zamówienie nie może otrzymać rabatu.
GET /orders/{id} udostępnia order.version jako dodatkowe pole zgodne wstecz.

```http
POST http://localhost:8080/orders/1/discount-increments
Content-Type: application/json

{"percentagePoints":"10","mode":"OPTIMISTIC","expectedVersion":1}
```

Odczytaj rzeczywistą version zamiast zakładać, że wynosi 1. OPTIMISTIC sprawdza
wersję wejściową, a @Version chroni również przed zmianą pomiędzy odczytem
i commitem. Nieaktualna wersja daje 409. RETRY ponawia wyłącznie wykryty
konflikt optymistyczny przez @Retry(maxRetries=5): jedna próba i maksymalnie
pięć ponowień. Każda próba wywołuje osobny bean z REQUIRES_NEW. Ponawia intencję dodania punktów, nie flush starej encji;
nie ponawia efektów zewnętrznych ani całego POST przy błędzie sieciowym.

PESSIMISTIC pobiera agregat przez port findOneForUpdate. Oczekiwanie SQL
ogranicza SET LOCAL lock_timeout, domyślnie 200 ms, maksymalnie 2000 ms.
Dla PostgreSQL nie zakładamy obsługi wszystkich dodatnich wartości hintu
jakarta.persistence.lock.timeout. SQLState 55P03 jest mapowany na 409.

ConcurrencyTest przeprowadza sześć scenariuszy na rzeczywistym PostgreSQL:

- dwie transakcje JDBC bez predykatu wersji odczytują 0 i zapisują 10/15:
  kontrolowany przykład starego, niechronionego SQL pozostawia 15;
- ten sam harmonogram z JPA/@Version odrzuca drugi commit, a świeży odczyt
  przy ponowieniu komendy prowadzi do 25;
- HTTP ze starą wersją daje 409 i pozostawia poprawny rabat;
- druga transakcja czeka na rzeczywistą blokadę potwierdzoną w pg_stat_activity,
  po zwolnieniu odczytuje 10 i kończy z 25;
- krótki timeout zwraca kontrolowane 409, a kolejna operacja przechodzi po
  zwolnieniu blokady;
- osiem konkurencyjnych komend porównuje konflikty, odrzucenia i p95.

Pomiar trafia do target/concurrency/comparison.json. Jest lokalnym pomiarem
małej próbki, nie uniwersalnym twierdzeniem o przewadze strategii. Liczba
utrwalonych punktów odpowiada liczbie udanych komend; odrzucone komendy nie
zmieniają stanu. Test bazowy celowo omija kontrolę wersji przez JDBC — właściwe
operacje aplikacji nadal korzystają z JPA i @Version.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom Order z bazą i sprawdź scenariusz konfliktu blokady.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
