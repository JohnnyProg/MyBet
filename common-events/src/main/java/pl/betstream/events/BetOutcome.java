package pl.betstream.events;

/** How a settled bet ended, carried by {@link BetSettledEvent}. */
public enum BetOutcome {
    /** The selection matched the result; the bet pays {@code stake × odds}, truncated to the cent. */
    WON,
    /** The selection did not match the result; the bet pays nothing. */
    LOST
}
