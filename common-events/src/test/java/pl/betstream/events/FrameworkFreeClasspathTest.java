package pl.betstream.events;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Guards the rule that event contracts are plain Java: none of these framework types may be
 * reachable from this module's classpath.
 */
class FrameworkFreeClasspathTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "org.springframework.context.ApplicationContext",
            "jakarta.persistence.Entity",
            "org.apache.kafka.clients.producer.Producer"
    })
    void frameworkTypeIsNotOnClasspath(String className) {
        assertThrows(ClassNotFoundException.class, () -> Class.forName(className));
    }
}
