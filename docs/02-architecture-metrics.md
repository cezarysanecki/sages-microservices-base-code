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
