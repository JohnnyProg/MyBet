package pl.betstream.bet.domain;

import java.util.Arrays;

/** Result of a finished match, with its 1X2 code. */
public enum MatchResult {
    HOME_WIN("1"),
    DRAW("X"),
    AWAY_WIN("2");

    private final String code;

    MatchResult(String code) {
        this.code = code;
    }

    /** The 1X2 code: {@code 1}, {@code X} or {@code 2}. */
    public String code() {
        return code;
    }

    /** @throws IllegalArgumentException if {@code code} is not {@code 1}, {@code X} or {@code 2} */
    public static MatchResult fromCode(String code) {
        return Arrays.stream(values())
                .filter(result -> result.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown match result code '" + code + "'"));
    }
}
