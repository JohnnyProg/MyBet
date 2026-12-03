package pl.betstream.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.wallet.application.port.out.WalletDirectory;
import pl.betstream.wallet.application.port.out.WalletSummary;

class ListWalletsServiceTest {

    private final List<Integer> limits = new ArrayList<>();
    private final List<WalletSummary> stored = List.of(new WalletSummary(UUID.randomUUID(), new BigDecimal("70.00"),
            new BigDecimal("30.00"), Instant.parse("2026-12-03T10:00:00Z")));
    private final WalletDirectory directory = limit -> {
        limits.add(limit);
        return stored;
    };
    private final ListWalletsService service = new ListWalletsService(directory);

    @Test
    void delegatesTheLimit() {
        assertThat(service.recent(7)).isSameAs(stored);
        assertThat(limits).containsExactly(7);
    }

    @Test
    void rejectsLimitOutOfRange() {
        assertThatThrownBy(() -> service.recent(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recent(501)).isInstanceOf(IllegalArgumentException.class);
        assertThat(limits).isEmpty();
    }
}
