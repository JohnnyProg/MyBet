package pl.betstream.bet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import pl.betstream.bet.application.port.out.MatchRepository;

/** Enforces the hexagonal rules from openspec/CLAUDE.md (invariant 1). */
@AnalyzeClasses(packages = "pl.betstream.bet", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule domainIsFrameworkFree = noClasses()
            .that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "jakarta.persistence..", "org.apache.kafka..")
            .because("domain must not depend on Spring, JPA or Kafka")
            // The skeleton's domain package is still empty.
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule domainDoesNotDependOnOuterLayers = noClasses()
            .that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("..application..", "..adapters..")
            .because("dependencies point inwards: adapters -> application -> domain")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule applicationDoesNotDependOnAdapters = noClasses()
            .that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAPackage("..adapters..")
            .because("dependencies point inwards: adapters -> application -> domain");

    /** bet-placement design D2: contract types (common-events) enter bet-service only at its adapters. */
    @ArchTest
    static final ArchRule coreDoesNotDependOnEventContracts = noClasses()
            .that().resideInAnyPackage("..domain..", "..application..")
            .should().dependOnClassesThat().resideInAPackage("pl.betstream.events..")
            .because("Kafka payloads are built and read in the adapters; the core uses its own types");

    /** live-odds: the odds read path never touches the database (design D4). */
    @ArchTest
    static final ArchRule oddsUseCasesDoNotTouchTheDatabase = noClasses()
            .that().resideInAPackage("..application..")
            .and().haveSimpleNameContaining("Odds")
            .should().dependOnClassesThat().belongToAnyOf(MatchRepository.class)
            .orShould().dependOnClassesThat().resideInAnyPackage(
                    "..adapters.outbound.persistence..", "jakarta.persistence..", "org.springframework.data.jpa..",
                    "org.springframework.jdbc..", "java.sql..", "javax.sql..")
            .because("odds are served from the cache only, never from the database");
}
