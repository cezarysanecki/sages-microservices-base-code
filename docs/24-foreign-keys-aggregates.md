# 24 — N+1 i współdzielony cache produktów

```bash
docker compose --profile cache up -d --wait redis
PRODUCT_CACHE_ENABLED=true java -jar api-gateway/target/quarkus-app/quarkus-run.jar
curl -i http://localhost:8078/order-details/1
curl -i http://localhost:8082/diagnostics/products
curl -i -X DELETE http://localhost:8078/cache/products/1
```

Uruchom także Order, Product i Consula jak w 18. GET /diagnostics/products
pokazuje licznik odczytów Product w danej instancji; przy replikach porównuj
sumę liczników, przed i po jednej operacji kompozycji.

CompositionService korzysta z osobnego ProductDetailsProvider. Provider ma
limit czterech równoległych operacji i używa cache-aside: najpierw Redis,
następnie Product, a zapis wyłącznie dla statusu AVAILABLE. Ceny pozostają
tekstowe i dokładne. Klucz products:v1:{id} zawiera wersję kontraktu.
TTL domyślnie 60 sekund, od zapisu; trafienia nie przedłużają życia wpisu.
To jawny maksymalny okres nieaktualności, a nie założenie, że cena się nie zmienia.

Cache jest włączany PRODUCT_CACHE_ENABLED=true, więc można porównać oba
warianty. Zatrzymanie Redisa omija cache i odczytuje Product; błąd cache nie
jest brakiem produktu. Operacja Redis ma timeout 200 ms. Po błędzie omijamy
Redis przez sekundę, aby N pozycji nie zużyło N kolejnych timeoutów.
Nie zapisujemy UNAVAILABLE ani NOT_FOUND. Endpoint invalidation zwraca 503,
jeśli nie potwierdzono usunięcia; nie pozoruje udanej aktualizacji cache.

RedisProductCacheTest wykonuje rzeczywiste HTTP i Redis. Dla 1,10,100 pozycji
potwierdza N odczytów bez cache, N przy zimnym cache i zero przy ciepłym.
Dowód target/cache/calls.json. Test TTL zmienia cenę źródłową, najpierw widzi
wartość z cache, później świeżą w granicach TTL, a następna zmiana jest widoczna
od razu po unieważnieniu. Pozostałe testy potwierdzają niebuforowanie błędu
oraz bypass przy rzeczywiście zatrzymanym (pause) kontenerze Redis.

ServiceDiscoveryIT uruchamia również prawdziwy Redis i Product z licznikami
odczytów. Sprawdza jeden odczyt przy pierwszej kompozycji, brak odczytu drugiej
repliki przy ciepłym cache i nowy odczyt po invalidation. Nie opiera wyniku
wyłącznie na czasie odpowiedzi. Testy wcześniejszej kompozycji pozostają bez cache.

Redis jest opcjonalną zależnością z obsługiwanym obejściem. Wyłączono jego
automatyczny readiness check, aby zatrzymanie cache nie usuwało sprawnego
gatewaya z ruchu. Awarię nadal widać w logach i zachowaniu operacji cache.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom profil `cache` z Redisem oraz Gateway z `PRODUCT_CACHE_ENABLED=true`.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
