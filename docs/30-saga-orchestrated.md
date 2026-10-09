# 30 — saga z orkiestracją

Podstawowe zadanie w książce pokazuje rezerwację → płatność → zakończenie,
albo odmowę płatności → zwolnienie rezerwacji → kompensację.
POST /orders/{id}/simple-process uruchamia SimpleSaga, a GET pod tą samą
ścieżką odczytuje jej stan. Powtórny POST zwraca ten sam sagaId.
SimpleSagaStore i uczestnicy korzystają z Panache, a wywołania między usługami
z deklaratywnych MicroProfile REST Client. Nie ma wspólnej transakcji baz.
Niepotwierdzony wynik daje MANUAL_INTERVENTION zamiast kompensacji w ciemno.

Ten checkpoint zawiera także opcjonalną trwałą sagę: /orders/{id}/process,
worker z outbox/inbox, dzierżawami i historią. Uruchamia ją SAGA_ENABLED=true.
Pełne pliki i scenariusze restartów są w opcjonalnym rozszerzeniu książki.
SAGA_ENABLED=false pozostawia podstawowy wariant niezależny od workera.
SagaIT sprawdza sukces, kompensację, powtórzenie startu oraz odzyskiwanie
trwałego wariantu po kontrolowanych przerwaniach.
