# Rozwiązania warsztatu architektury mikroserwisów

Samodzielne repozytorium rozwiązań zadań 01–36. Każdy branch zawiera stan systemu po danym zadaniu oraz wcześniejsze rozwiązania.

Wymagania: JDK 25, Maven 3.9+ i Docker Compose. Wersje bibliotek i obrazów odpowiadają książce zadań.

Branch powstaje kolejno z poprzedniego etapu. Commit rozwiązania następuje po przejściu testów. Lista docelowych branchy: [docs/branches.json](docs/branches.json). Dostępne etapy sprawdzisz przez `git branch --list`.

Na branchu rozwiązania uruchom `bash scripts/verify.sh` z katalogu repozytorium. Testy integracyjne używają własnych kontenerów i portów; nie korzystają z danych lokalnych usług. Instrukcja uruchomienia ręcznego jest w opisie etapu.

Archiwum uczestnika otwiera się na `01-ddd`, z pełnym rozwiązaniem zadania 1.
Do kolejnego rozwiązania przejdziesz np. przez `git switch 02-architecture-metrics`.
