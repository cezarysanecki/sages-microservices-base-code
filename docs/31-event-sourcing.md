# 31 — Event Sourcing

Nowy model korzysta z /v2/orders i oddzielnych tabel event_order_stream, stored_order_event i event_order_snapshot. Nie zastępuje tabel ani procesu Sagi z poprzedniego zadania. Stan powstaje z niemutowalnych, typowanych zdarzeń uporządkowanych po wersji strumienia. Datę utworzenia wyznaczamy w UTC; cena i rabat korzystają z value objects zadania 01.

Przy tworzeniu POST /v2/orders podaj customerId; po włączeniu security musi odpowiadać tokenowi. Odpowiedź 201 zawiera orderId oraz ETag: "1". POST /v2/orders/{id}/items, POST /discount (JSON string procentu) i PUT /place wymagają If-Match z ostatnim ETag. Brak daje 428, niepoprawny nagłówek 400, konflikt 409. GET zwraca state i total z kwotą jako tekst. Każda operacja sprawdza właściciela także dla namespace v2.

Zapis najpierw waliduje odtworzony stan, następnie atomowo aktualizuje wersję głowy WHERE stream_version=:expected i zapisuje zdarzenie w tej samej transakcji PostgreSQL. Równolegli autorzy nie mogą zapisać tej samej wersji; rollback cofa głowę i zdarzenie. Nie łączymy transakcji Kafki i bazy w pozorną transakcję rozproszoną.

POST /v2/orders/{id}/snapshot zapisuje stan wyprowadzony przez serwer z pełnego replay. Snapshot ma wersję, schemaVersion=1 i SHA-256; nie jest źródłem prawdy. GET /replay pokazuje liczbę odtworzonych zdarzeń, a /replay?full=true ignoruje snapshot. Poprawny snapshot i późniejszy ogon dają ten sam stan; uszkodzony lub nieobsługiwany snapshot powoduje pełny replay. Nieobsługiwany schemat zdarzenia lub luka w historii daje widoczny błąd. Zdarzenia nie są usuwane.

Weryfikacja: EventSourcingTest używa prawdziwego PostgreSQL oraz HTTP. Sprawdza kwoty ponad 2^53, HALF_UP, walutę, blokadę zmian po złożeniu, rollback, dwóch współbieżnych autorów, niemutowalność snapshotu, pełny replay i snapshot+ogon, uszkodzony checksum i jawny błąd schematu. AuthIT sprawdza dostęp właściciela dla JWT i OIDC.

Uruchom: mvn -B -pl order-service -Dtest=EventSourcingTest test, a przed commitem pełne bash scripts/verify.sh. Infrastruktura i uruchomienie usług pozostają opisane w README i zadaniu 26. Przy restarcie ustaw schema-management.strategy=none.

Historia używa dziedziczenia encji JPA JOINED: StoredOrderEvent przechowuje metadane, a StoredOrderCreated, StoredOrderItemAdded, StoredOrderDiscountApplied i StoredOrderPlaced mają osobne tabele szczegółów. Zdarzenia nie mają kolumny payload. Snapshot pozostaje opcjonalnym JSON-em. EventSourcingTest dodatkowo sprawdza wszystkie podtypy, złączenia tabel, dokładną kwotę oraz rollback tabel podtypów.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom wskazany wyżej `EventSourcingTest`; nie dochodzi nowy kontener.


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
