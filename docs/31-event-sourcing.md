# 31 — Event Sourcing

Nowy model korzysta z /v2/orders i oddzielnych tabel event_order_stream, stored_order_event i event_order_snapshot. Nie zastępuje tabel ani procesu Sagi z poprzedniego zadania. Stan powstaje z niemutowalnych, typowanych zdarzeń uporządkowanych po wersji strumienia. Datę utworzenia wyznaczamy w UTC; cena i rabat korzystają z value objects zadania 01.

Przy tworzeniu POST /v2/orders podaj customerId; po włączeniu security musi odpowiadać tokenowi. Odpowiedź 201 zawiera orderId oraz ETag: "1". POST /v2/orders/{id}/items, POST /discount (JSON string procentu) i PUT /place wymagają If-Match z ostatnim ETag. Brak daje 428, niepoprawny nagłówek 400, konflikt 409. GET zwraca state i total z kwotą jako tekst. Każda operacja sprawdza właściciela także dla namespace v2.

Zapis najpierw waliduje odtworzony stan, następnie atomowo aktualizuje wersję głowy WHERE stream_version=:expected i zapisuje zdarzenie w tej samej transakcji PostgreSQL. Równolegli autorzy nie mogą zapisać tej samej wersji; rollback cofa głowę i zdarzenie. Nie łączymy transakcji Kafki i bazy w pozorną transakcję rozproszoną.

POST /v2/orders/{id}/snapshot zapisuje stan wyprowadzony przez serwer z pełnego replay. Snapshot ma wersję, schemaVersion=1 i SHA-256; nie jest źródłem prawdy. GET /replay pokazuje liczbę odtworzonych zdarzeń, a /replay?full=true ignoruje snapshot. Poprawny snapshot i późniejszy ogon dają ten sam stan; uszkodzony lub nieobsługiwany snapshot powoduje pełny replay. Nieobsługiwany schemat zdarzenia lub luka w historii daje widoczny błąd. Zdarzenia nie są usuwane.

Weryfikacja: EventSourcingTest używa prawdziwego PostgreSQL oraz HTTP. Sprawdza kwoty ponad 2^53, HALF_UP, walutę, blokadę zmian po złożeniu, rollback, dwóch współbieżnych autorów, niemutowalność snapshotu, pełny replay i snapshot+ogon, uszkodzony checksum i jawny błąd schematu. AuthIT sprawdza dostęp właściciela dla JWT i OIDC.

Uruchom: mvn -B -pl order-service -Dtest=EventSourcingTest test, a przed commitem pełne bash scripts/verify.sh. Infrastruktura i uruchomienie usług pozostają opisane w README i zadaniu 26. Przy restarcie ustaw schema-management.strategy=none.

Historia używa dziedziczenia encji JPA JOINED: StoredOrderEvent przechowuje metadane, a StoredOrderCreated, StoredOrderItemAdded, StoredOrderDiscountApplied i StoredOrderPlaced mają osobne tabele szczegółów. Zdarzenia nie mają kolumny payload. Snapshot pozostaje opcjonalnym JSON-em. EventSourcingTest dodatkowo sprawdza wszystkie podtypy, złączenia tabel, dokładną kwotę oraz rollback tabel podtypów.
