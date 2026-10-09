# Pomiar Parquet

ReportingTest: 100003 pozycji, 100 produktów, dwie waluty, 200 grup.
Wyniki pełnego skanu i preagregacji są identyczne, kwoty dokładne także >Long.MAX_VALUE.
Przykładowe rzeczywiste uruchomienie 8 października 2026:

| Miara | Detail | Summary |
|---|---:|---:|
| Wiersze | 100003 | 200 |
| Bajty plików | 328693 | 2456 |
| Mediana 5 raportów po rozgrzewce (ms) | 86.20 | 54.44 |
| Przygotowanie (ms) | eksport 316.46 | dodatkowo 146.89 |

Orientacyjnie ceil(146.89/(86.20-54.44)) = 5 raportów na snapshot.
To wynik tej maszyny, po rozgrzewce i z cache systemu operacyjnego.
Metryki I/O z UI nie były zbierane w automatycznym teście; nie utożsamiamy
bajtów plików z bajtami odczytanymi. Log testu zawiera plany FileScan obu
raportów. Summary nie zawiera order_id i nie odpowiada na pytanie o jedno
zamówienie. Powtórzenie testu zapisuje aktualne pomiary w target/reporting-evidence.
