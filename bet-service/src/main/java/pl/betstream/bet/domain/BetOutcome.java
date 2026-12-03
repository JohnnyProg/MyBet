package pl.betstream.bet.domain;

/** How a settled bet ended; becomes the bet's {@link BetStatus}. */
public enum BetOutcome {
    WON,
    LOST;

    BetStatus status() {
        return switch (this) {
            case WON -> BetStatus.WON;
            case LOST -> BetStatus.LOST;
        };
    }
}
