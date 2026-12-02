package pl.betstream.bet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OddsTest {

    static Odds odds(UUID matchId, long version) {
        return new Odds(matchId, "1X2", new BigDecimal("2.10"), new BigDecimal("3.40"), new BigDecimal("3.00"),
                version, Instant.parse("2026-12-02T12:00:00Z"));
    }

    private final Odds version5 = odds(UUID.randomUUID(), 5);

    @Test
    void supersedesWhenNothingIsCached() {
        assertThat(version5.supersedes(null)).isTrue();
    }

    @Test
    void supersedesOlderVersion() {
        assertThat(version5.supersedes(4L)).isTrue();
        assertThat(version5.supersedes(1L)).isTrue();
    }

    @Test
    void doesNotSupersedeEqualVersion() {
        assertThat(version5.supersedes(5L)).isFalse();
    }

    @Test
    void doesNotSupersedeNewerVersion() {
        assertThat(version5.supersedes(6L)).isFalse();
    }

    @Test
    void versionMustBePositive() {
        assertThatThrownBy(() -> odds(UUID.randomUUID(), 0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("0");
    }

    @Test
    void priceOfEachSelection() {
        assertThat(version5.price(MatchResult.HOME_WIN)).isEqualByComparingTo("2.10");
        assertThat(version5.price(MatchResult.DRAW)).isEqualByComparingTo("3.40");
        assertThat(version5.price(MatchResult.AWAY_WIN)).isEqualByComparingTo("3.00");
    }

    @Test
    void priceOfNullSelectionIsRejected() {
        assertThatThrownBy(() -> version5.price(null)).isInstanceOf(NullPointerException.class);
    }
}
