# 19 — brama HTTP

Uruchom infrastrukturę i usługi jak w 18, następnie gateway:

```bash
mvn package -DskipTests
java -jar api-gateway/target/quarkus-app/quarkus-run.jar
curl -i http://localhost:8078/gateway/product-service/v1/products/1
curl -i http://localhost:8078/gateway/order-service/orders \
  -H 'Content-Type: application/json' -H 'X-Request-ID: demo-19' \
  -d '{"customerId":1}'
```

Gateway nasłuchuje na 8078 i dopuszcza wyłącznie order-service, product-service,
payments-service. Payments również otrzymał rejestrację HTTP z zadania 18;
SERVICE_REGISTRATION_ENABLED=true i ADVERTISED_HOST są wymagane w jego terminalu.
Consul wybiera tylko passing; pusty katalog lub awaria zależności daje 503,
nieznana usługa 404, przekroczenie budżetu 504.

Surowe path/query, body i statusy przechodzą bez interpretacji. Wielowartościowe
nagłówki, w tym Set-Cookie, pozostają wielowartościowe. Filtrowane są hop-by-hop
oraz dodatkowe nazwy wskazane w Connection, w obu kierunkach. Location do tej
samej usługi jest przepisywany na ścieżkę gatewaya; przekierowanie do zewnętrznego
hosta pozostaje zewnętrzne. JDK client nie śledzi redirectów.

X-Request-ID (maksymalnie 64 bezpieczne znaki) przechodzi do upstream,
odpowiedzi i logów. Log nie zawiera Authorization, query ani body.
Gateway nie implementuje jeszcze autoryzacji — zostanie dodana w 26.

GatewayHttpExecutor jest oddzielnym beanem. GET/HEAD mogą powtórzyć błędy I/O,
maksymalnie trzy wywołania klienta HTTP w jednym budżecie 1500 ms, obejmującym
Consul i pobranie całego body. Transport JDK może sam ponowić bezpieczne GET
przy zerwaniu połączenia; budżet pozostaje wspólny. Modyfikujące metody mają
jedno wywołanie, również przy niejednoznacznym zerwaniu połączenia.
Limit request/response wynosi 1 MiB (413/502), a BodySubscriber anuluje odbiór
zanim bufor przekroczy limit. Timeout anuluje future, także przy body bez końca.

To proxy buforujące. Nie obsługuje SSE, WebSocket ani przesyłania dużych plików.
Zerwanie klienta nie powoduje natychmiastowego anulowania w JAX-RS; pozostała
praca ma ten sam krótki deadline i limit pamięci. Wariant streaming wymaga
propagacji anulowania oraz backpressure i osobnych limitów.

GatewayTest używa rzeczywistego Consula i serwera HTTP: kodowane/repeated query,
POST body, nagłówki dynamiczne, Set-Cookie, status 404, HEAD, 304, redirect,
413/502, body bez końca, odłączenie klienta i brak powtórzenia POST. Testy
wykonują sieciowe żądania, nie zastępują transportu mockiem.

GatewayHttp2IT uruchamia rzeczywiste Order i gateway, PostgreSQL, RabbitMQ,
Kafka oraz Consula. Wymusza HTTP/2 i sprawdza bezpośrednie oraz przekierowane
POST/GET. Pseudo nagłówki HTTP/2 (np. :status) są usuwane przed przekazaniem
odpowiedzi do JAX-RS; endpoint nie może traktować ich jak zwykłych pól HTTP.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom stos z etapu 18 i Gateway; sprawdź routing przez port 8078.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
