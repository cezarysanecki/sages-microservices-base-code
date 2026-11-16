# 03 — reguły architektury

`bash scripts/verify.sh` uruchamia reguły ArchUnit na klasach produkcyjnych:
granice domain/adapter, położenie Resource, cykle agregatów i wstrzykiwanie
przez konstruktor. Własna reguła sprawdza trzy konkretne value objects jako
niemutowalne rekordy; asercja liczby klas uniemożliwia pusty test po literówce.

Test negatywny importuje osobno fixture `BadDomain` z kodu testowego.
Reguła musi wykryć zależność do OrderResource i wskazać obie klasy w raporcie.
Fixture nie jest częścią aplikacji. Zwykły import produkcji wyklucza testy.

Model z etapu 01 ma adnotacje Jacksona w domenie. Zakaz tych adnotacji jest
opcjonalną refaktoryzacją w instrukcji; tutaj chronimy obowiązkowe granice
pakietów i niemutowalność. Mapowanie kontraktów API rozwijamy w dalszych etapach.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Nie dochodzi nowa infrastruktura; uruchom testy ArchUnit.
