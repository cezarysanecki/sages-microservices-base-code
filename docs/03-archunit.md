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
