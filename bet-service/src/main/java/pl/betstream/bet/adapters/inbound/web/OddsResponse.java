package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import pl.betstream.bet.domain.Odds;

@Schema(description = "Latest odds of a match")
public record OddsResponse(
        UUID matchId,
        @Schema(example = "1X2") String market,
        @Schema(description = "Price per selection", example = "{\"1\": 2.10, \"X\": 3.40, \"2\": 3.00}")
        Map<String, BigDecimal> odds,
        @Schema(description = "Per-match version, increasing with every update", example = "17") long version,
        Instant updatedAt) {

    static OddsResponse from(Odds odds) {
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        prices.put("1", odds.home());
        prices.put("X", odds.draw());
        prices.put("2", odds.away());
        return new OddsResponse(odds.matchId(), odds.market(), prices, odds.version(), odds.updatedAt());
    }
}
