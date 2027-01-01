package com.homeservice.api.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Ledger settings per market, under {@code homeservice.ledger.markets.<market id>}. A market
 * without settings, or a setting left out, uses {@link LedgerPolicy#ILLUSTRATIVE}.
 * <p>
 * OPEN-QUESTION: (P0.27 pull request, open questions 1 and 2) no real values exist yet; see
 * {@link LedgerPolicy}. Once markets hold tax configuration (Design §13.1), these settings may move
 * there.
 *
 * @param markets the settings of each market, by market ID
 */
@ConfigurationProperties("homeservice.ledger")
public record LedgerProperties(@Nullable Map<UUID, Market> markets) {

	public LedgerProperties {
		markets = (markets != null) ? Map.copyOf(markets) : Map.of();
		// Fails start-up on an invalid setting, rather than the first posting in that market.
		markets.values().forEach(LedgerProperties::toPolicy);
	}

	/**
	 * One market's settings.
	 *
	 * @param withholdingRate the share of gross provider pay withheld as tax, for example 0.02
	 * @param withholdingRounding how the withheld amount is rounded, for example HALF_UP
	 * @param earningsHoldPeriod how long an earning stays pending after the work, for example P3D; at
	 * least the market's guarantee-claim window (ledger.yaml Q1)
	 * @param payStatementPeriod the pay statement period; CALENDAR_MONTH is the only one (Q6)
	 */
	public record Market(@Nullable BigDecimal withholdingRate, @Nullable RoundingMode withholdingRounding,
			@Nullable Duration earningsHoldPeriod, @Nullable PayStatementPeriod payStatementPeriod) {

	}

	/** The policy of one market: its settings, with the illustrative placeholder for any left out. */
	LedgerPolicy policyFor(UUID marketId) {
		return toPolicy(this.markets.get(marketId));
	}

	private static LedgerPolicy toPolicy(@Nullable Market market) {
		if (market == null) {
			return LedgerPolicy.ILLUSTRATIVE;
		}
		LedgerPolicy fallback = LedgerPolicy.ILLUSTRATIVE;
		return new LedgerPolicy((market.withholdingRate() != null) ? market.withholdingRate() : fallback.withholdingRate(),
				(market.withholdingRounding() != null) ? market.withholdingRounding() : fallback.withholdingRounding(),
				(market.earningsHoldPeriod() != null) ? market.earningsHoldPeriod() : fallback.earningsHoldPeriod(),
				(market.payStatementPeriod() != null) ? market.payStatementPeriod() : fallback.payStatementPeriod());
	}

}
