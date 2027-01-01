package com.homeservice.api.ledger;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.markets.MarketSettingsContent;
import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The current market's ENABLED payout channels: its {@code payouts} settings section in effect now
 * (markets.yaml PayoutsSettingsContent), in their configured order, with the institutions the
 * ledger's {@code payoutInstitutions} setting lists for each ({@link PayoutPolicy}).
 * <p>
 * The markets module publishes no reader of its settings sections for other modules yet, so this
 * reads the section's published version through the administration module's versioning API (the
 * config type {@value #PAYOUTS_TYPE}, key {@value #PAYOUTS_KEY}) as the markets module's published
 * {@link PayoutsSettings} record (Follow-ups: a published reader in the markets module, which this
 * class then calls instead). A market whose section is not published has no channels.
 */
@Component
class PayoutChannels {

	/** The markets module's config type of its {@code payouts} section ({@code markets.<section>}). */
	static final String PAYOUTS_TYPE = "markets.payouts";

	/** The key of every markets settings section. */
	static final String PAYOUTS_KEY = "default";

	private final ConfigVersions versions;

	private final ConfigType type;

	private final PayoutProperties properties;

	private final Clock clock;

	PayoutChannels(ConfigVersions versions, List<ConfigType> types, PayoutProperties properties, Clock clock) {
		this.versions = versions;
		this.type = types.stream()
			.filter(candidate -> candidate.name().equals(PAYOUTS_TYPE))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("No config type " + PAYOUTS_TYPE + " is registered"));
		this.properties = properties;
		this.clock = clock;
	}

	/** The market's ENABLED channels, in their configured order. */
	List<PayoutChannelView> enabled() {
		UUID marketId = MarketScope.require();
		PayoutPolicy policy = this.properties.policyFor(marketId);
		return this.versions.activeAt(this.type, PAYOUTS_KEY, this.clock.instant())
			.map(version -> version.content().read(MarketSettingsContent.class))
			.filter(PayoutsSettings.class::isInstance)
			.map(PayoutsSettings.class::cast)
			.map(PayoutsSettings::channels)
			.orElse(List.of())
			.stream()
			.filter(channel -> Boolean.TRUE.equals(channel.enabled()))
			.map(channel -> new PayoutChannelView(channel.code(), channel.kind(), channel.names(),
					policy.institutionsOf(channel.code())))
			.toList();
	}

	/** The ENABLED channel with this code, if the market has one. */
	Optional<PayoutChannelView> enabled(String code) {
		return enabled().stream().filter(channel -> channel.code().equals(code)).findFirst();
	}

}
