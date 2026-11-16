# 26 — JWT, role, właściciel zasobu i opcjonalne OIDC

Każda z czterech usług weryfikuje HTTP JWT przez rozszerzenie Quarkusa. Domyślnie
training.auth.enabled=true. Starsze testy Quarkusa wyłączają weryfikator JWT i adapter uprawnień.
Wcześniejsze testy uruchomionych jarów używają jednorazowego klucza publicznego
i wyłączonego adaptera; nie zachowują klucza prywatnego. AuthIT sprawdza zabezpieczenie uruchomionych aplikacji z flagą true.
Podpis RS256, issuer api-gateway, audience training-api, tolerancja zegarów 1 s.
W użytej SmallRye JWT 4.6.4 wartość 0 nie zastępuje domyślnej tolerancji 60 s;
test wygasłego tokenu poza tolerancją wykrył ten błąd konfiguracji.

Z katalogu repozytorium:

```bash
mkdir -p .local/secrets
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out .local/secrets/private_key.pem
openssl pkey -in .local/secrets/private_key.pem -pubout -out .local/secrets/public_key.pem
chmod 600 .local/secrets/private_key.pem
export JWT_PUBLIC_KEY="file:$(pwd)/.local/secrets/public_key.pem"
TOKEN_ALICE=$(java fixtures/JwtToken.java .local/secrets/private_key.pem 42 USER)
TOKEN_BOB=$(java fixtures/JwtToken.java .local/secrets/private_key.pem 43 USER)
TOKEN_ADMIN=$(java fixtures/JwtToken.java .local/secrets/private_key.pem 42 ADMIN)
# Uruchom usługi jak w 18–20; JWT_PUBLIC_KEY powtórz w każdym terminalu.
curl -i -X POST http://localhost:8078/gateway/order-service/orders \
  -H "Authorization: Bearer $TOKEN_ALICE" -H 'Content-Type: application/json' -d '{"customerId":42}'
curl -i -H "Authorization: Bearer $TOKEN_ALICE" http://localhost:8080/orders/1
curl -i -H "Authorization: Bearer $TOKEN_BOB" http://localhost:8080/orders/1
curl -i -H "Authorization: Bearer $TOKEN_ALICE" http://localhost:8078/order-details/42
```

Klucz prywatny jest poza aplikacjami, w ignorowanym .local. Generator JDK wydaje
pięciominutowy token do laboratorium, nie jest produkcyjnym logowaniem. Nie ma
niezabezpieczonego /login. Usługi otrzymują wyłącznie lokalizację publicznego klucza.

USER i ADMIN mogą wykonywać własne operacje Order. Każdy odczyt i zmiana
zamówienia, również wersja/projekcja CQRS, sprawdza niezmiennego właściciela.
Body tworzenia z niezgodnym customerId daje 403; komenda otrzymuje ID z tokenu.
ADMIN nie omija kontroli właściciela. Synchronizacja wszystkich cen, rebuild,
RPC laboratoryjne Payments, snapshoty i invalidation wymagają ADMIN. Publiczne
GET katalogu Product pozostają publiczne; zmiany i diagnostyka wymagają ADMIN.
Auth filter kontroluje HTTP; wewnętrzny Kafka/gRPC wymaga odrębnej ochrony sieci
w produkcji. Domena nie zależy od JWT, JAX-RS ani SecurityIdentity.

Proxy przekazuje Authorization; odbiorca ponownie weryfikuje token. Kompozycja
przechwytuje nagłówek przed fan-out i przekazuje go jawnie do każdego zadania.
Nie trzyma tożsamości w polu singletonu. /auth/me w czterech usługach pokazuje
subject/customerId bez zapisywania tokenu do logów; /oidc-lab służy klientowi z książki.

AuthIT uruchamia cztery rzeczywiste jary, trzy PG, Kafka, Rabbit i Consul. Sprawdza
brak/uszkodzenie/wygaśnięcie/zły klucz/issuer/audience, role, brak customer claim,
właściciela w odczycie i zmianie, sfałszowane body oraz rzeczywiste proxy i kompozycję
z dokładną kwotą >2^53. Dowody w system-tests/target/auth, bez prywatnego klucza i tokenów.

## Opcjonalny wariant OIDC

```bash
docker compose -f compose-oidc.yml -p workshop-oidc up -d
# Zaczekaj na discovery realm workshop pod http://localhost:8180.
mvn -B -pl order-service,payments-service,product-service,api-gateway \
  -Dauth.extension=quarkus-oidc -Dquarkus.profile=prod,oidc \
  -Dquarkus.package.output-directory=oidc -DskipTests -DskipITs package
# Uruchom każdą usługę z profilu prod,oidc i jarem target/oidc/quarkus-run.jar,
# zachowując ustawienia DB, brokerów i discovery z wcześniejszych etapów.
# Przykładowo gateway:
java -Dquarkus.profile=prod,oidc -jar api-gateway/target/oidc/quarkus-run.jar
TOKEN_ALICE=$(java OidcLabClient.java token alice)
java OidcLabClient.java smoke
java OidcLabClient.java smoke --expiry
```

Wersja OIDC zastępuje rozszerzenie JWT przez parametr auth.extension. Profile
application-oidc.properties wskazują issuer workshop, publiczny JWKS, audience
training-api i realm_access/roles. Bez client secret, opaque tokenów i fallback
introspekcji. Każdy odbiorca korzysta z tego samego wystawcy. Domyślne JWT jary
pozostają w target/quarkus-app; wariant OIDC jest osobno w target/oidc.
Realm ma alice/42/USER, bob/43/USER, viewer/44/VIEWER oraz negatywnego klienta
wrong-audience-cli i realm foreign. Hasła *-lab są wyłącznie laboratoryjne.
Password grant jest lokalnym skrótem; produkcyjne logowanie ludzi wymaga Code+PKCE.

scripts/checks/26-oidc.sh automatycznie buduje wariant i powtarza AuthIT z prawdziwym
Keycloakem. Potwierdza discovery i JWKS, macierz HTTP i gotowy OidcLabClient smoke,
wygaśnięcie niezmienionego tokenu. Testowa kopia realm ma lifespan 10 s; ręczna
konfiguracja ma 60 s. Ten check wchodzi w pełne verify przed commitem.

[Quarkus JWT](https://quarkus.io/version/3.40/guides/security-jwt/),
[OIDC bearer verification](https://quarkus.io/guides/security-oidc-bearer-token-authentication/).

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Wygeneruj klucze JWT w `.local/secrets`; opcjonalny OIDC uruchom przez `compose-oidc.yml`.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.


Nie uruchamiaj tego etapu na JDK 26. Apache Spark używany od etapu 25 odwołuje
się do `jdk.internal.ref.Cleaner`; na tej maszynie poprawnie działa JDK 25.


Przed ręcznym uruchomieniem usług wygeneruj klucze opisane w etapie 26 i przekaż
każdemu procesowi absolutne `JWT_PUBLIC_KEY=file:/.../.local/secrets/public_key.pem`.
Bez klucza proces wystartuje, ale endpointy health zwrócą HTTP 500 przy
inicjalizacji weryfikatora JWT.
