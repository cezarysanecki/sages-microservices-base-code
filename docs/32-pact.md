Podstawowy wariant kończy się na lokalnym pliku Pact i weryfikacji providera. Broker, publikacja wyników oraz can-i-deploy są opcjonalnym rozszerzeniem. Rozwiązanie i test systemowy poniżej obejmują również to rozszerzenie.

# 32 — Pact i bramka wdrożenia

ProductPactConsumerTest uruchamia rzeczywisty klient REST ProductApi i ProductLookup przeciw mockowi Pact. Dwa kontrakty dotyczą ceny USD ponad 2^53 (tekst JSON, dokładny long w domenie) i 404 bez produktu. Nazwy uczestników: orders i products. Pakt powstaje w order-service/target/pacts/orders-products.json. ProductPactProviderTest weryfikuje lokalny artefakt na rzeczywistym Quarkusie i PostgreSQL. Jawne stany providera przygotowują rekordy przez JDBC, ponieważ callback @State może działać poza kontekstem CDI rozszerzenia. Profile testowe pozostają niezabezpieczone wyłącznie w izolowanym środowisku.

PactBrokerIT uruchamia prawdziwy Broker, PostgreSQL, Kafka, RabbitMQ oraz oba JAR-y. Publikuje kontrakt przez przypięty pact-cli, pobiera go w ProductPactBrokerTest z Brokera i publikuje wynik. Sprawdza także rzeczywistą synchronizację cen Order: duża cena jest dokładna, a 404 zachowuje dotychczasową cenę 7. Deployment zapisuje dopiero przy działających procesach; na końcu wyrejestrowuje je.

Przed commitem brancha katalog roboczy nie ma jeszcze własnego SHA commita. Test tworzy osobny, lokalny Git snapshot dokładnych źródeł, które przeszły już test konsumenta i lokalnego providera w reaktorze. Publikuje SHA tego niezmiennego snapshotu, a nie poprzedni SHA rozwiązania. Źródła snapshotu i SHA są wskazane w system-tests/target/pact-broker/snapshot-path.txt oraz source-sha.log. To artefakt testu; nie zmienia branchy rozwiązania. W CI po commicie używaj jego SHA z czystego checkoutu.

Kontrolowana zmiana działa przez proxy przed rzeczywistym Product: usuwa tylko price z rzeczywistego JSON-u. Konfiguracja transformacji jest zapisana i wykonywana z oddzielnego snapshotu Git (breaking SHA). Kontrakt i stany pozostają bez zmian. Weryfikacja musi wykazać brak pola price, opublikować niezgodny wynik i zablokować can-i-deploy dla tej wersji. Wersja kompatybilna nadal przechodzi. Żaden broken deployment nie jest rejestrowany.

Przed commitem uruchom bash scripts/verify.sh. Pełna bramka generuje Pacty, sprawdza lokalnego providera i wykonuje PactBrokerIT. Dowody: system-tests/target/pact-broker/evidence.txt, good-verification.log, breaking-verification.log, can-good.log, can-breaking.log i can-restored.log.

Ręczne laboratorium: docker compose -f compose-pact.yml up -d --wait. Użyj source version SHA i gałęzi z czystego checkoutu. Polecenia publikacji, weryfikacji, tworzenia środowiska, can-i-deploy i record-deployment są podane w książce. Broker działa na localhost:9292; konfiguracja jest wyłącznie lokalna i nie posiada HA ani trwałości po usunięciu kontenerów.

Quarkiverse Pact 1.6.1 jest przypięte; testy nie polegają na trybie continuous testing. Sprawdzają oba rozszerzenia na Quarkusie 3.40.1.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `compose-pact.yml` i sprawdź Pact Broker pod `http://localhost:9292`.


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
