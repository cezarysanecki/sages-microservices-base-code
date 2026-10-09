package pl.sages.order;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*;
import static org.junit.jupiter.api.Assertions.*;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.jmolecules.ddd.annotation.AggregateRoot;
import org.jmolecules.ddd.annotation.Entity;
import org.jmolecules.ddd.annotation.ValueObject;
import org.junit.jupiter.api.Test;

class DddArchitectureTest {
    static final ArchRule AGGREGATES =
            noClasses()
                    .that()
                    .areAnnotatedWith(AggregateRoot.class)
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..infrastructure..");
    static final ArchRule VALUES =
            classes()
                    .that()
                    .areAnnotatedWith(ValueObject.class)
                    .should(
                            new ArchCondition<JavaClass>("be immutable records") {
                                public void check(JavaClass c, ConditionEvents events) {
                                    boolean valid =
                                            c.isRecord()
                                                    && c.getFields().stream()
                                                            .allMatch(
                                                                    f ->
                                                                            f.getModifiers()
                                                                                    .contains(
                                                                                            JavaModifier
                                                                                                    .FINAL));
                                    events.add(
                                            new SimpleConditionEvent(
                                                    c,
                                                    valid,
                                                    c.getName() + " must be an immutable record"));
                                }
                            });

    @Test
    void validatesModelRoles() {
        var classes =
                new ClassFileImporter()
                        .withImportOption(new ImportOption.DoNotIncludeTests())
                        .importPackages("pl.sages.order");
        AGGREGATES.check(classes);
        VALUES.check(classes);
        classes()
                .that()
                .areAnnotatedWith(Entity.class)
                .should()
                .resideInAPackage("..domain..")
                .check(classes);
        classes()
                .that()
                .areAnnotatedWith(Entity.class)
                .should(
                        new ArchCondition<JavaClass>("hide creation and mutation") {
                            public void check(JavaClass c, ConditionEvents events) {
                                c.getConstructors()
                                        .forEach(
                                                ctor -> {
                                                    if (ctor.getModifiers()
                                                            .contains(JavaModifier.PUBLIC)) {
                                                        events.add(
                                                                SimpleConditionEvent.violated(
                                                                        ctor,
                                                                        c.getName()
                                                                                + " public entity"
                                                                                + " constructor"));
                                                    }
                                                });
                                c.getMethods()
                                        .forEach(
                                                m -> {
                                                    if (m.getName().startsWith("set")
                                                            && m.getModifiers()
                                                                    .contains(
                                                                            JavaModifier.PUBLIC)) {
                                                        events.add(
                                                                SimpleConditionEvent.violated(
                                                                        m,
                                                                        c.getName()
                                                                                + " public entity"
                                                                                + " setter"));
                                                    }
                                                });
                            }
                        })
                .check(classes);
        assertEquals(
                2, classes.stream().filter(c -> c.isAnnotatedWith(AggregateRoot.class)).count());
        assertEquals(1, classes.stream().filter(c -> c.isAnnotatedWith(Entity.class)).count());
        assertEquals(4, classes.stream().filter(c -> c.isAnnotatedWith(ValueObject.class)).count());
    }

    @Test
    void identifiesAggregateViolationWithoutRelyingOnClassName() {
        var report =
                AGGREGATES.evaluate(
                        new ClassFileImporter()
                                .importClasses(pl.sages.order.domain.fixture.WrongAggregate.class));
        assertTrue(report.hasViolation());
        assertTrue(report.getFailureReport().toString().contains("WrongAggregate"));
    }

    @Test
    void identifiesMutableValueObjectWithoutRelyingOnClassName() {
        var report =
                VALUES.evaluate(
                        new ClassFileImporter()
                                .importClasses(pl.sages.order.domain.fixture.MutableValue.class));
        assertTrue(report.hasViolation());
        assertTrue(report.getFailureReport().toString().contains("MutableValue"));
    }
}
