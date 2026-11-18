# 00 — notatki architektoniczne

## SOA a mikroserwisy

SOA nie jest wyłącznie technicznym podziałem systemu. Usługi mogą odpowiadać
zdolnościom biznesowym, ale w typowej korporacyjnej implementacji często są
spajane przez:

- centralną szynę ESB,
- wspólne kontrakty i schematy, np. SOAP, WSDL i XML,
- wspólny model danych przedsiębiorstwa,
- centralne transformacje, routing i orkiestrację,
- jednolite governance i proces zatwierdzania zmian.

Usługi mogą być oddzielnymi jednostkami wdrożeniowymi, ale zmiana jednej z
nich często wymaga zmiany konfiguracji ESB, wspólnych schematów albo
uzgodnienia z centralnym zespołem.

Mikroserwisy przesuwają granicę autonomii dalej. Usługa powinna być
właścicielem swojej odpowiedzialności biznesowej, danych, kontraktu i cyklu
wdrożenia. Wspólna infrastruktura nadal istnieje, ale powinna realizować
funkcje techniczne, a nie przejmować centralną logikę biznesową.

Typowe różnice nie tworzą ostrej granicy definicyjnej:

| Klasyczna SOA | Mikroserwisy |
|---|---|
| integracja systemów przedsiębiorstwa | autonomia bounded contextów |
| częsta centralna orkiestracja w ESB | logika procesu bliżej usług |
| centralne standardy i governance | decentralizacja decyzji |
| możliwe współdzielenie modeli lub baz | własność danych przez usługę |
| zależne procesy wydawania zmian | niezależne wdrażanie i skalowanie |
| częsty podział według warstw technicznych | odpowiedzialność zespołu end-to-end |

SOA może stać się głównie technicznym podziałem, gdy usługi reprezentują
warstwy lub mechanizmy, np. `ValidationService` albo `DatabaseService`,
zamiast samodzielnych zdolności biznesowych. Mikroserwisy można traktować
jako bardziej autonomiczną i zdecentralizowaną odmianę architektury
zorientowanej na usługi, a nie jej całkowite przeciwieństwo.

## Model aktorowy

Model aktorowy znajduje się na innym poziomie abstrakcji niż SOA i
mikroserwisy. SOA i mikroserwisy opisują granice odpowiedzialności, własności
i wdrożenia usług. Aktorzy opisują sposób zarządzania stanem, współbieżnością
i komunikacją.

Aktor:

- posiada własny, izolowany stan,
- odbiera wiadomości przez skrzynkę,
- przetwarza wiadomości sekwencyjnie,
- komunikuje się asynchronicznie,
- może tworzyć innych aktorów i nadzorować ich awarie.

Model aktorowy może zostać użyty wewnątrz mikroserwisu:

```text
Order Service
├── aktor zamówienia 123
├── aktor zamówienia 124
└── aktor zamówienia 125
```

Mikroserwis pozostaje wtedy jednostką wdrożenia, odpowiedzialności biznesowej
i własności danych, a aktor jest jednostką stanu i współbieżności. Rozproszony
system aktorów nie staje się automatycznie architekturą mikroserwisową.

Najkrótsze rozróżnienie:

- SOA i mikroserwisy odpowiadają na pytanie: gdzie przebiegają granice usług?
- model aktorowy odpowiada na pytanie: jak bezpiecznie przetwarzać stan i
  wiadomości współbieżnie?

Technologie aktorowe, takie jak Akka/Pekko lub Orleans, nie usuwają problemów
systemu rozproszonego. Przezroczystość lokalizacji nie powinna ukrywać
opóźnień sieci, utraty wiadomości ani częściowych awarii.
