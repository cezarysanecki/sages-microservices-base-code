# 04 — semantyka modelu DDD

`bash scripts/verify.sh`. Order implementuje AggregateRoot<Order, OrderId>,
OrderItem implementuje Entity<Order, Long>. Role modelu, tożsamość i powiązania
są oznaczone adnotacjami jMolecules; oba konteksty mają package-info.java.

OrderId jest rekordem Identifier, mapowanym jako EmbeddedId. Adapter repozytorium
pobiera numer z sekwencji PostgreSQL `order_identifiers` i przypisuje go dokładnie
raz przed persist. Nie umieszczamy GeneratedValue wewnątrz rekordu EmbeddedId:
przypisanie identyfikatora jest jawne i sprawdzone na używanej wersji Hibernate.
`import.sql` tworzy sekwencję; nie ma narzędzia migracji. Schemat warsztatowy
jest odtwarzany. Zewnętrzny kontrakt HTTP nadal przyjmuje numery identyfikatorów.

ArchUnit chroni granice pakietów i konstruktor injection. Dodatkowe reguły
jMolecules wybierają agregaty, encje i value objects na podstawie semantycznych
adnotacji: encje ukrywają konstruktory/settery, agregaty nie znają adapterów,
value objects są niemutowalnymi rekordami. Negatywne fixture pokazują błąd
agregatu i mutowalnego value objectu niezależnie od ich nazw.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Nie dochodzi nowa infrastruktura; uruchom Order jak w etapie 01.
