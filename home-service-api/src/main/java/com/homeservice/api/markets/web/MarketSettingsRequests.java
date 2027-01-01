package com.homeservice.api.markets.web;

import java.time.Instant;

import com.homeservice.api.markets.MarketSettingsContent;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * The request bodies of the settings versions (markets.yaml). The content is read strictly
 * ({@link SettingsContentDeserializer}); lengths are checked by the controller (400) and the
 * content's rules by the service (422).
 */
final class MarketSettingsRequests {

	private MarketSettingsRequests() {
	}

	/** AdminMarketSettingsDraftInput. */
	record AdminMarketSettingsDraftInput(@Nullable String changeSummary,
			@NotNull @JsonDeserialize(using = SettingsContentDeserializer.class) MarketSettingsContent content) {

	}

	/** AdminMarketSettingsDraftUpdate. */
	record AdminMarketSettingsDraftUpdate(@NotNull Long lockVersion, @Nullable String changeSummary,
			@NotNull @JsonDeserialize(using = SettingsContentDeserializer.class) MarketSettingsContent content) {

	}

	/** AdminMarketSettingsPublication. */
	record AdminMarketSettingsPublication(@NotNull Long lockVersion, @Nullable Instant effectiveFrom) {

	}

	/** AdminMarketSettingsSubmission. */
	record AdminMarketSettingsSubmission(@NotNull Long lockVersion, @Nullable Instant effectiveFrom,
			@Nullable String note) {

	}

	/** The checker's decision. */
	enum Decision {

		APPROVE, REJECT

	}

	/** AdminMarketSettingsDecision: {@code reason} is required to REJECT (400 otherwise). */
	record AdminMarketSettingsDecision(@NotNull Long lockVersion, @NotNull Decision decision, @Nullable String reason) {

	}

	/** AdminMarketSettingsDiscard. */
	record AdminMarketSettingsDiscard(@NotNull Long lockVersion, @Nullable String reason) {

	}

	/** AdminMarketSettingsCancellation. */
	record AdminMarketSettingsCancellation(@NotNull Long lockVersion, @NotNull String reason) {

	}

}
