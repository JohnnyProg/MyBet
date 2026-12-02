package pl.betstream.events;

import java.util.List;

/** Selection codes of the 1X2 market; also the possible results of a finished match. */
public final class Selections {

    /** Home win. */
    public static final String HOME = "1";
    /** Draw. */
    public static final String DRAW = "X";
    /** Away win. */
    public static final String AWAY = "2";

    /** All selections, in display order. */
    public static final List<String> ALL = List.of(HOME, DRAW, AWAY);

    private Selections() {
    }
}
