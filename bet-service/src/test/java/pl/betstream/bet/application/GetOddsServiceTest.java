package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.domain.Odds;
import pl.betstream.bet.domain.OddsNotFoundException;

class GetOddsServiceTest {

    private final InMemoryOddsCache cache = new InMemoryOddsCache();
    private final GetOddsService service = new GetOddsService(cache);

    @Test
    void returnsCachedOdds() {
        UUID matchId = UUID.randomUUID();
        Odds odds = new Odds(matchId, "1X2", new BigDecimal("2.10"), new BigDecimal("3.40"), new BigDecimal("3.00"),
                17, Instant.parse("2026-12-02T12:00:00Z"));
        cache.saveIfNewer(odds);

        assertThat(service.get(matchId)).isEqualTo(odds);
    }

    @Test
    void missingOddsThrowNotFound() {
        UUID matchId = UUID.randomUUID();

        assertThatThrownBy(() -> service.get(matchId))
                .isInstanceOf(OddsNotFoundException.class)
                .hasMessageContaining(matchId.toString());
    }

    @Test
    void dependsOnlyOnOddsCache() {
        Constructor<?>[] constructors = GetOddsService.class.getConstructors();
        assertThat(constructors).hasSize(1);
        assertThat(constructors[0].getParameterTypes()).containsExactly(OddsCache.class);

        assertThat(Arrays.stream(GetOddsService.class.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers()))
                .map(Field::getType))
                .containsExactly(OddsCache.class);
    }
}
