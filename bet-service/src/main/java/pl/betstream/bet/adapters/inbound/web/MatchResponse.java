package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchResult;

@Schema(description = "A match in the catalog")
public record MatchResponse(
        UUID id,
        String homeTeam,
        String awayTeam,
        Instant kickoffAt,
        @Schema(allowableValues = {"CREATED", "STARTED", "FINISHED"}) String status,
        @Schema(description = "1X2 result; null unless the match is FINISHED", allowableValues = {"1", "X", "2"},
                nullable = true) String result) {

    static MatchResponse from(Match match) {
        return new MatchResponse(match.id(), match.homeTeam(), match.awayTeam(), match.kickoffAt(),
                match.status().name(), match.result().map(MatchResult::code).orElse(null));
    }
}
