package pl.betstream.settlement.domain;

/** How a settled bet ended. */
public enum Outcome {
    /** The selection matched the result: the bet pays {@code stake × odds}, truncated to the cent. */
    WON,
    /** The selection did not match the result: the bet pays nothing. */
    LOST
}
