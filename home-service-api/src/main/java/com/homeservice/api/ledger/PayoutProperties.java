package com.homeservice.api.ledger;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The ledger's payout settings per market, under {@code homeservice.ledger.payouts.markets.<market
 * id>}. A market without settings, or a setting left out, uses {@link PayoutPolicy#ILLUSTRATIVE}.
 * <p>
 * The contract puts these in the ledger's module section of the market settings (ledger.yaml
 * PAYOUTS, CONFIGURATION), but no module can register a section yet (markets.yaml MODULE
 * SECTIONS, Follow-ups), so they are application configuration until then, every value
 * ILLUSTRATIVE.
 *
 * @param markets the settings of each market, by market ID
 */
@ConfigurationProperties("homeservice.ledger.payouts")
public record PayoutProperties(@Nullable Map<UUID, Market> markets) {

	public PayoutProperties {
		markets = (markets != null) ? Map.copyOf(markets) : Map.of();
		// Fails start-up on an invalid setting, rather than the first payout in that market.
		markets.values().forEach(PayoutProperties::toPolicy);
	}

	/**
	 * One market's payout settings.
	 *
	 * @param payoutMethodCoolingOff how long after it is added a payout method is usable (Q6)
	 * @param minimumPayout the smallest amount paid, in the market's currency (Q3)
	 * @param payoutInstitutions per payout channel code, the institutions it pays to
	 */
	public record Market(@Nullable Duration payoutMethodCoolingOff, @Nullable BigDecimal minimumPayout,
			@Nullable Map<String, List<PayoutInstitution>> payoutInstitutions) {

	}

	/** The policy of one market: its settings, with the illustrative placeholder for any left out. */
	PayoutPolicy policyFor(UUID marketId) {
		return toPolicy(this.markets.get(marketId));
	}

	private static PayoutPolicy toPolicy(@Nullable Market market) {
		PayoutPolicy fallback = PayoutPolicy.ILLUSTRATIVE;
		if (market == null) {
			return fallback;
		}
		return new PayoutPolicy(
				(market.payoutMethodCoolingOff() != null) ? market.payoutMethodCoolingOff()
						: fallback.payoutMethodCoolingOff(),
				(market.minimumPayout() != null) ? market.minimumPayout() : fallback.minimumPayout(),
				(market.payoutInstitutions() != null) ? market.payoutInstitutions() : fallback.payoutInstitutions());
	}

}
