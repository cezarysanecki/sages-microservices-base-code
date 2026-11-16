# 30 — saga z orkiestracją

Podstawowe zadanie w książce pokazuje rezerwację → płatność → zakończenie,
albo odmowę płatności → zwolnienie rezerwacji → kompensację.
POST /orders/{id}/simple-process uruchamia SimpleSaga, a GET pod tą samą
ścieżką odczytuje jej stan. Powtórny POST zwraca ten sam sagaId.
SimpleSagaStore i uczestnicy korzystają z Panache, a wywołania między usługami
z deklaratywnych MicroProfile REST Client. Nie ma wspólnej transakcji baz.
Niepotwierdzony wynik daje MANUAL_INTERVENTION zamiast kompensacji w ciemno.

Ten checkpoint zawiera także opcjonalną trwałą sagę: /orders/{id}/process,
worker z outbox/inbox, dzierżawami i historią. Uruchamia ją SAGA_ENABLED=true.
Pełne pliki i scenariusze restartów są w opcjonalnym rozszerzeniu książki.
SAGA_ENABLED=false pozostawia podstawowy wariant niezależny od workera.
SagaIT sprawdza sukces, kompensację, powtórzenie startu oraz odzyskiwanie
trwałego wariantu po kontrolowanych przerwaniach.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom Order, Payments, Product, brokery i bank stub; sprawdź zakończenie lub kompensację sagi.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.


Nie uruchamiaj tego etapu na JDK 26. Apache Spark używany od etapu 25 odwołuje
się do `jdk.internal.ref.Cleaner`; na tej maszynie poprawnie działa JDK 25.


Przed ręcznym uruchomieniem usług wygeneruj klucze opisane w etapie 26 i przekaż
każdemu procesowi absolutne `JWT_PUBLIC_KEY=file:/.../.local/secrets/public_key.pem`.
Bez klucza proces wystartuje, ale endpointy health zwrócą HTTP 500 przy
inicjalizacji weryfikatora JWT.


Podman sam dodaje aliasy `host.docker.internal` i `host.containers.internal`.
Nie używaj dockerowego mapowania `host.docker.internal:host-gateway`, którego
serwer Podman 5.5 nie potrafi utworzyć.
