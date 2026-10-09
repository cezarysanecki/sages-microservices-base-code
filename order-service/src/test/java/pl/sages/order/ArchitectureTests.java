package pl.sages.order;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.*;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

class ArchitectureTests {
    static final ArchRule DOMAIN_BOUNDARY =
            noClasses()
                    .that()
                    .resideInAPackage("..domain..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage("..infrastructure..", "jakarta.ws.rs..");
    private final JavaClasses production =
            new ClassFileImporter()
                    .withImportOption(new ImportOption.DoNotIncludeTests())
                    .importPackages("pl.sages.order");

    @Test
    void boundaries() {
        DOMAIN_BOUNDARY.check(production);
    }

    @Test
    void resourceLocation() {
        classes()
                .that()
                .haveSimpleNameEndingWith("Resource")
                .should()
                .resideInAPackage("..infrastructure.web..")
                .check(production);
    }

    @Test
    void domainCycles() {
        slices().matching("pl.sages.order.domain.(*)..")
                .should()
                .beFreeOfCycles()
                .check(production);
    }

    @Test
    void constructorInjection() {
        fields().should().notBeAnnotatedWith(Inject.class).check(production);
    }

    @Test
    void valueObjectsAreImmutableRecordsAndSelectionIsNotEmpty() {
        var selected =
                production.stream()
                        .filter(c -> c.getPackageName().equals("pl.sages.order.domain.order"))
                        .filter(c -> c.getSimpleName().matches("Price|Quantity|Discount"))
                        .toList();
        assertEquals(3, selected.size(), "Selection must cover all three monetary value objects");
        selected.forEach(
                c -> {
                    assertTrue(c.isRecord(), c.getName());
                    assertTrue(
                            c.getFields().stream()
                                    .allMatch(
                                            f ->
                                                    f.getModifiers()
                                                            .contains(
                                                                    com.tngtech.archunit.core.domain
                                                                            .JavaModifier.FINAL)),
                            c.getName());
                });
    }

    @Test
    void detectsControlledViolationAndReportsClassAndBoundary() {
        var fixture =
                new ClassFileImporter()
                        .importClasses(pl.sages.order.domain.fixture.BadDomain.class);
        var report = DOMAIN_BOUNDARY.evaluate(fixture);
        assertTrue(report.hasViolation());
        String message = report.getFailureReport().toString();
        assertTrue(message.contains("BadDomain"), message);
        assertTrue(message.contains("OrderCommandResource"), message);
    }
}
