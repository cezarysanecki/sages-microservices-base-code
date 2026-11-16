# 13 — HTTP cache dla Product

```bash
docker compose up -d --wait product-db
mvn -f product-service/pom.xml quarkus:dev
```

GET /products/{id} zwraca sześć pól dotychczasowej reprezentacji. ETag to SHA-256
tych samych danych serializowanych przez mapper odpowiedzi; identyfikator encji
ani Object.hashCode nie wykrywają zmian reprezentacji. Cena pozostaje tekstem
z całkowitą liczbą najmniejszych jednostek waluty.

If-None-Match obsługuje pojedynczy tag, listę, słaby tag i wildcard. Dopasowanie
daje 304 bez treści, z ETag, Last-Modified i Cache-Control. Brak produktu daje 404.
Pole last_modified jest aktualizowane callbackami JPA i przechowuje Instant UTC.
Last-Modified ma rozdzielczość sekund; warunek sprawdzamy ETagiem, także dla dwóch
zmian w tej samej sekundzie. PUT /products/{id} pozwala sprawdzić zmianę zasobu.

Cache-Control: private, max-age=3600 pozwala prywatnemu klientowi używać odpowiedzi
przez godzinę bez kontaktu z serwerem. Rewalidację w ćwiczeniu wymuszamy wysłaniem
If-None-Match. Sam ETag nie powiadamia klienta o zmianach podczas max-age.

Przykłady w product-service/products.http. ProductHttpCacheTest sprawdza stabilność tagu,
304 bez treści, zmianę ceny ponad zakres dokładności double i odrzucenie błędnej
aktualizacji bez zmiany danych. Test przywraca produkt po modyfikacji.

Pełna weryfikacja: `bash scripts/verify.sh`.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `product-db` i Product; sprawdź ETag oraz żądanie warunkowe.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
