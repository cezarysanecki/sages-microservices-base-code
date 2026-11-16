# 08 — ewolucja Protobuf

Właściciel: Payments. Kontrakt v1 jest w
`payments-service/src/main/proto/payment/v1/payment.proto`; Order konsumuje
identyczną kopię. Automatyczna kontrola porównuje pliki przed Buf. Bazowy,
niezmieniany schemat jest w `contracts/payment-baseline/`.

`bash scripts/verify.sh` generuje modele obu usług, uruchamia testy starego
oraz nowego klienta, lint i breaking w Buf 1.73.0. Sam kontrakt:
`bash scripts/checks/08-protobuf.sh`. Wymagany Docker; nie instaluj Buf lokalnie.

Nowy enum ma STATUS_UNSPECIFIED=0, a nowe pole current_status numer 3.
Legacy_status zachowuje numer 2 i jest deprecated. Kwota nadal jest int64,
nie double. Testowy stary model generuje się ze schematu src/test/proto pod
osobną przestrzenią nazw Java; jest to rzeczywisty kod starego modelu.

Testy binarne: stary model czyta nowy rekord, pomija nieznane pole 3 i zachowuje
je przy ponownej serializacji; nowy model czyta stary rekord i otrzymuje
STATUS_UNSPECIFIED dla brakującego pola. Nie zakładamy, że oznacza ono WAITING.

Kontrola kontraktu musi odrzucić int64 → string, ponowne wykorzystanie numeru 2
oraz usunięcie wygenerowanego API legacy_status. Komunikaty są w
`.verification/protobuf/`. Po usunięciu pola z rezerwacją nazwy i numeru,
WIRE i WIRE_JSON akceptują zgodność wiadomości, FILE nadal odrzuca zmianę
API źródłowego. WIRE chroni format binarny; WIRE_JSON dodatkowo nazwy/format
JSON; FILE dodatkowo wygenerowane typy i metody używane przez kod klienta.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom `bash scripts/checks/08-protobuf.sh`; nie dochodzi nowy kontener.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
