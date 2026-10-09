Podstawowy wariant książki używa @RateLimit i @Bulkhead w jednej instancji. Poniższe rozwiązanie zawiera również opcjonalny wariant współdzielonego limitu Redis. throttling.http sprawdza podstawowe endpointy bez potrzeby uruchamiania drugiej repliki.

# 28 — Rate limiting i bulkhead

Product udostępnia `/limits/local`, `/limits/shared`, `/limits/bulkhead` i `/limits/bulkhead/stats`. Lokalny SmallRye `@RateLimit(5/60s)` liczy wywołania beana w jednym procesie, Redis `WATCH/MULTI/EXEC` utrzymuje wspólną pulę pięciu prób na klienta przez 60 s od pierwszej próby. Odrzucenia nie zwiększają licznika ani TTL. Limit ma `429`, dodatni `Retry-After` i `X-Instance`; awaria/niepoprawny stan licznika daje `503`, a nie nowe pięć prób.

Domyślne security z etapu 26 wymaga USER; klucz klienta pochodzi z potwierdzonego tokenu. Nagłówek nie pozwala zmienić klienta. Wyłącznie po jawnym wyłączeniu adaptera security w lokalnym laboratorium stosujemy `X-Lab-Client: A|B`. Cały właściwy Product jest wtedy niezabezpieczony: używaj izolowanego środowiska.

Z katalogu głównego:

```bash
docker compose -f compose-limits.yml -p workshop-limits up -d
mvn -f product-service/pom.xml package
```

W dwóch terminalach, z kluczem publicznym JWT przygotowanym według zadania 26:

```bash
java -Dtraining.auth.enabled=false -Dquarkus.redis.hosts=redis://localhost:16379 -Dquarkus.http.port=8082 -Dlab.instance=a -jar product-service/target/quarkus-app/quarkus-run.jar
```

```bash
java -Dtraining.auth.enabled=false -Dquarkus.redis.hosts=redis://localhost:16379 -Dquarkus.http.port=8086 -Dlab.instance=b -Dquarkus.hibernate-orm.schema-management.strategy=none -jar product-service/target/quarkus-app/quarkus-run.jar
```

Pierwsza replika tworzy schemat. Uruchom ją przed drugą. Przy restartach obu użyj `schema-management.strategy=none`, aby zachować dane. Domyślna baza Product jest z `compose.yaml`. Port 8083 pozostaje portem banku.

```bash
java Burst.java local A 10
java Burst.java local B 0
java Burst.java shared A 5
java Burst.java shared B 5
```

Pierwszy scenariusz zaczyna nowy proces/okno lokalne. Przed współbieżnym scenariuszem wyczyść wyłącznie laboratoryjne klucze:

```bash
docker compose -f compose-limits.yml -p workshop-limits exec -T redis redis-cli DEL training:rate-limit:products:A training:rate-limit:products:B
java Burst.java shared A 5 60 20
```

`RateLimitIT` uruchamia prawdziwego Postgresa, Redis i dwa procesy Product. Weryfikuje jeden proces 5/10, dwa procesy 10/10 i brak nowej puli dla B lokalnie; współdzielone A=5/10, B=5/10 oraz 5/60 współbieżnie. Sprawdza malejący TTL, odnowienie po wygaśnięciu, restart repliki bez resetu kwoty, kontrolowane 503 podczas pauzy Redisa i po kluczu bez TTL oraz odzyskanie po awarii. Osobno uruchamia usługi z JWT i potwierdza 401/403, wspólny limit Alice na obu replikach, ignorowanie zmiany nagłówka oraz oddzielną pulę Boba. Test uruchamia także bez zmian klienta `Burst.java` z książki (60 żądań, 20 wątków). Wyniki: `system-tests/target/limits/evidence.txt` oraz `burst-cli.log`.

Bulkhead przepuszcza dwie synchroniczne operacje na proces, bez kolejki. Praca trwa 500 ms. Test 20 równoczesnych prób potwierdza cztery sukcesy przy dwóch procesach, maksimum dwa na każdy oraz zwolnienie zasobu po kontrolowanym wyjątku. Wariant semafora Order ma test zapobiegający zarówno wyciekowi pozwolenia po wyjątku, jak i dodaniu pozwolenia po odrzuceniu.

Timeout Redis 500 ms ogranicza pojedyncze operacje. Deadline 500 ms ogranicza ponawianie konfliktów; rozpoczęta transakcja może zakończyć się po nim. Redis nie obniża ogólnej gotowości katalogu, ale limitowane API odmawia pracy, gdy nie zna kwoty. Lokalny FIXED i współdzielone okno od pierwszej próby mają różne granice: porównujemy burst w obrębie okna. Redis w tym laboratorium nie gwarantuje zachowania liczników po własnym restarcie. `Burst.java` nie ponawia żądań.

API: [SmallRye Rate Limit](https://smallrye.io/docs/smallrye-fault-tolerance/6.4.2/reference/rate-limit.html), [Quarkus Redis transactions](https://quarkus.io/guides/redis-reference/).

Odczyty GET i PTTL mogą pochodzić z różnych chwil. Stan sprawdzamy dopiero po EXEC: konflikt WATCH oznacza ponowienie, a trwały licznik bez TTL oznacza 503. Test powtarza burst 60/20 dziesięć razy na dwóch rzeczywistych replikach.
