# 02 — metryki zależności i wykres A–I

Pełne instrukcje, kod i objaśnienia metryk znajdują się w zadaniu 2 książki.
Z katalogu głównego uruchom:

```bash
mvn -pl order-service -Dtest=ArchitectureMetricsTest test
mvn -pl order-service test-compile org.codehaus.mojo:exec-maven-plugin:3.6.3:java \
  -Dexec.mainClass=pl.sages.order.ArchitectureMetricsPlot \
  -Dexec.classpathScope=test \
  -Dexec.args="order-service/target/architecture-metrics/components.csv order-service/target/architecture-metrics/components-ai.png"
```

CSV, podsumowanie Lakosa i PNG są w order-service/target/architecture-metrics.
Wykres XChart ma I na osi poziomej, A na pionowej i ciąg główny A+I=1.
Ca/Ce liczą różne komponenty; D=|A+I−1|. CCD sumuje osiągalne komponenty
(w tym własny), ACD=CCD/n, RACD=CCD/n², NCCD porównuje CCD z referencyjnym
zrównoważonym drzewem binarnym. NCCD może przekroczyć 1.
Zachowaj baseline, dodaj kontrolowane naruszenie domain → infrastructure,
porównaj raport i wykres, a następnie cofnij naruszenie.

## Jak interpretować wynik

W tym ćwiczeniu komponentem nie jest moduł Maven, lecz główny pakiet pod
`pl.sages.order`. Pakiety `domain.order` i `domain.inventory` tworzą więc
komponent `domain`, a `infrastructure.web` i `infrastructure.persistence`
tworzą komponent `infrastructure`.

`Ca` i `Ce` liczą różne komponenty, nie liczbę importów ani odwołań pomiędzy
klasami. Jeżeli infrastruktura używa dwudziestu typów domenowych, nadal jest
to jedna zależność `infrastructure → domain`.

`I = Ce / (Ca + Ce)` opisuje kierunek sprzężeń, ale ukrywa ich skalę.
Komponenty z `Ca=1, Ce=0` i `Ca=100, Ce=0` mają `I=0`, chociaż potencjalny
koszt niekompatybilnej zmiany ich kontraktu jest zupełnie inny. Wysokie `Ce`
może wynikać z roli orkiestratora lub adaptera i samo w sobie nie jest błędem.

`A` mierzy składniową abstrakcyjność publicznych typów. W bazowym raporcie
`domain` ma `A=0.2`, ponieważ abstrakcjami są dwa z dziesięciu publicznych
typów: `OrderRepository` i `DiscountPolicy`. Sam interfejs nie gwarantuje
jednak stabilnego kontraktu. Zmiana jego sygnatury nadal może złamać klientów
i implementacje. Rzeczywista stabilność wynika także z odpowiedzialności,
zmienności pojęcia biznesowego, kompatybilnego rozwijania API i testów
kontraktowych.

Położenie domeny w „strefie bólu” oznacza, że jest stabilna strukturalnie i
w większości konkretna. Nie stanowi to automatycznego dowodu złej
architektury: encje i value objects naturalnie są konkretne. Nie należy
tworzyć sztucznych interfejsów tylko po to, aby przesunąć punkt na wykresie.
Metryki są sygnałem do sprawdzenia odpowiedzialności komponentu, kierunku
zależności i kosztu zmian, a nie samodzielnym werdyktem jakości. Szczególnie
warto obserwować trend pomiędzy wersjami analizowanymi przy tym samym
podziale komponentów.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Nie dochodzi nowa infrastruktura; uruchom test metryk architektury podany wyżej.
