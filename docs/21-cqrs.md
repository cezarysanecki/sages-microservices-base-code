# 21 — komendy, zapytania i projekcja

OrderCommandResource używa wyłącznie OrderCommandHandler z obiektami komend.
OrderQueryResource używa OrderQueryService z obiektami zapytań. Operacje domenowe
w OrderService zachowują sprawdzoną logikę i służą jako wewnętrzny komponent.
DTO odczytu nie zawiera encji ani value objects domeny. Mapowanie odbywa się
w transakcji i zachowuje kontrakt {order,items}, ceny tekstowe i quantity.value.
GET /orders i kompozycja z 20 pozostają synchroniczne.

Drugi model odczytu GET /order-views/{id} jest asynchroniczny. Każda komenda
zapisuje order_projection_job w tej samej transakcji co agregat. Worker co
200 ms blokuje zadania FOR UPDATE SKIP LOCKED, materializuje DTO w oddzielnej
tabeli order_projection i usuwa zadanie dopiero razem z commitem widoku.
Błędy pozostawiają zadanie; kilka zmian przed workerem może być złożonych w
jeden odczyt bieżącego stanu. To projekcja stanu, nie historia zdarzeń.

```bash
curl -i http://localhost:8080/order-views/1
curl -i -X POST http://localhost:8080/order-views/rebuild
```

Rebuild usuwa wyłącznie widoki i odtwarza zadania z istniejących agregatów;
worker wypełnia je ponownie. Endpoint administracyjny jest laboratoryjny,
w 26 otrzyma kontrolę dostępu. Repliki workera dzielą zadania blokadami SQL.
Projekcja i agregaty mają tę samą bazę w tym etapie; oddzielny serwis i CDC
są rozszerzeniem, nie warunkiem tego rozwiązania.

CqrsProjectionTest mierzy opóźnienie, zatrzymuje worker, porównuje stary widok
z nowym agregatem, weryfikuje rollback błędnej komendy i dokładną odbudowę.
Dowód w target/cqrs/projection-evidence.json. SystemWorkflowIT wyłącza worker,
zapisuje komendę, potwierdza trwały rekord SQL, zabija rzeczywisty proces Order,
restartuje go z zachowaniem schematu i sprawdza widok oraz agregat.
ServiceDiscoveryIT uruchamia również gateway i weryfikuje kompozycję prawdziwych
Order/Product po refaktoryzacji, włącznie z ceną większą od 2^53.

Naprawiono też no-op remove: usuwanie nieistniejącej pozycji pozostawia rabat
bez zmian, zamiast ponownie stosować politykę cenową.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom Order i sprawdź projekcję oraz odbudowę widoku.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
