package pl.sages.order;

import static java.util.Comparator.comparing;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.library.metrics.ArchitectureMetrics;
import com.tngtech.archunit.library.metrics.MetricsComponent;
import com.tngtech.archunit.library.metrics.MetricsComponents;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ArchitectureMetricsTest {

    private static final String BASE_PACKAGE = "pl.sages.order";

    @Test
    void writesArchitectureMetrics() throws IOException {
        var imported =
                new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages(BASE_PACKAGE);

        var measuredClasses =
                imported.stream()
                        .filter(
                                javaClass ->
                                        javaClass.getPackageName().startsWith(BASE_PACKAGE + "."))
                        .toList();

        MetricsComponents<JavaClass> components =
                MetricsComponents.from(measuredClasses, ArchitectureMetricsTest::topLevelComponent);

        assertTrue(components.size() >= 2, "Metryki wymagają co najmniej dwóch komponentów");

        var martin = ArchitectureMetrics.componentDependencyMetrics(components);
        var csv = new StringBuilder("component,Ca,Ce,A,I,D\n");

        components.stream()
                .sorted(comparing(MetricsComponent::getIdentifier))
                .forEach(
                        component -> {
                            String id = component.getIdentifier();
                            csv.append(
                                    String.format(
                                            Locale.ROOT,
                                            "%s,%d,%d,%.4f,%.4f,%.4f%n",
                                            id,
                                            martin.getAfferentCoupling(id),
                                            martin.getEfferentCoupling(id),
                                            martin.getAbstractness(id),
                                            martin.getInstability(id),
                                            martin.getNormalizedDistanceFromMainSequence(id)));
                        });

        var lakos = ArchitectureMetrics.lakosMetrics(components);
        String summary =
                String.format(
                        Locale.ROOT,
                        """
                        CCD=%d
                        ACD=%.4f
                        RACD=%.4f
                        NCCD=%.4f
                        """,
                        lakos.getCumulativeComponentDependency(),
                        lakos.getAverageComponentDependency(),
                        lakos.getRelativeAverageComponentDependency(),
                        lakos.getNormalizedCumulativeComponentDependency());

        Path reportDirectory = Path.of("target", "architecture-metrics");
        Files.createDirectories(reportDirectory);
        Files.writeString(reportDirectory.resolve("components.csv"), csv);
        Files.writeString(reportDirectory.resolve("summary.txt"), summary);

        System.out.println(csv);
        System.out.println(summary);
    }

    private static String topLevelComponent(JavaClass javaClass) {
        String relativePackage = javaClass.getPackageName().substring(BASE_PACKAGE.length() + 1);
        int separator = relativePackage.indexOf('.');
        return separator < 0 ? relativePackage : relativePackage.substring(0, separator);
    }
}
