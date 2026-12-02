package pl.betstream.oddsfeed.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OddsModelTest {

    private static final BigDecimal MIN_PRICE = new BigDecimal("1.01");

    @Test
    void pricesStayPlausibleOver1000Steps() {
        OddsModel model = OddsModel.randomStart(new Random(42));

        for (int i = 0; i < 1_000; i++) {
            Prices prices = model.step();

            assertThat(prices.home()).isGreaterThanOrEqualTo(MIN_PRICE);
            assertThat(prices.draw()).isGreaterThanOrEqualTo(MIN_PRICE);
            assertThat(prices.away()).isGreaterThanOrEqualTo(MIN_PRICE);
            assertThat(prices.overround()).as("overround at step %d: %s", i, prices).isBetween(1.0, 1.15);
            assertThat(prices.home().scale()).isEqualTo(2);
        }
    }

    @Test
    void pricesChangeBetweenSteps() {
        OddsModel model = OddsModel.randomStart(new Random(7));
        Prices previous = model.prices();
        int changed = 0;

        for (int i = 0; i < 100; i++) {
            Prices next = model.step();
            if (!next.equals(previous)) {
                changed++;
            }
            previous = next;
        }

        assertThat(changed).isGreaterThan(90);
    }

    @Test
    void sameSeedGivesSamePrices() {
        OddsModel first = OddsModel.randomStart(new Random(3));
        OddsModel second = OddsModel.randomStart(new Random(3));

        for (int i = 0; i < 10; i++) {
            assertThat(first.step()).isEqualTo(second.step());
        }
    }

    @Test
    void extremeProbabilitiesAreClampedAndPricesFloored() {
        OddsModel model = new OddsModel(0.999, 0.0005, 0.0005, new Random(1));
        Prices prices = model.prices();

        assertThat(prices.home()).isEqualByComparingTo(MIN_PRICE);
        assertThat(prices.overround()).isBetween(1.0, 1.15);
    }

    @Test
    void startingPricesAreSpreadAcrossMatches() {
        Random random = new Random(11);
        Set<Prices> starts = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            starts.add(OddsModel.randomStart(random).prices());
        }

        assertThat(starts).hasSizeGreaterThan(15);
    }
}
