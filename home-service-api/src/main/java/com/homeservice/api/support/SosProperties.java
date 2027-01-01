package com.homeservice.api.support;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The SOS settings, {@code home-service.support.sos.*} in {@code application.yaml} (support.yaml,
 * CONFIGURATION: support's section of the market settings is a follow-up; until then application
 * configuration). {@code defaults} apply to every market, and a market listed under {@code markets}
 * by its code uses its own values instead, so a market without an entry still raises alerts: a raise
 * is never refused. No defaults in code.
 * <p>
 * OPEN-QUESTION (P1.G0-C, Q7 and Q14; https://github.com/zekariass/home-service/pull/129): every value
 * is ILLUSTRATIVE until the owner sets it: the escalation after 2 minutes, the coordinates rounded to
 * 5 decimal places, a fix stale after 10 minutes, the location kept 30 days after RESOLVED.
 */
@ConfigurationProperties("home-service.support.sos")
record SosProperties(Settings defaults, @Nullable Map<String, Settings> markets) {

	SosProperties {
		Objects.requireNonNull(defaults, "home-service.support.sos.defaults");
		markets = (markets == null) ? Map.of() : Map.copyOf(markets);
	}

	/** The market's settings: its own entry, or the defaults. */
	Settings forMarket(@Nullable String code) {
		Settings own = (code == null || this.markets == null) ? null : this.markets.get(code);
		return (own != null) ? own : this.defaults;
	}

	/**
	 * One market's SOS settings.
	 * @param escalateAfter an alert still OPEN this long after the raise is flagged {@code escalated}
	 * ({@code sosEscalateAfterMinutes}, Q14)
	 * @param coordinateDecimalPlaces stored coordinates are rounded to this many decimal places, 0 to 6
	 * ({@code sosCoordinateDecimalPlaces})
	 * @param fixStaleAfter a fix taken more than this before it was received is shown {@code stale}
	 * ({@code sosFixStaleAfterMinutes})
	 * @param locationRetention the coordinates are deleted this long after the alert is RESOLVED
	 * ({@code sosLocationRetentionDays}, Q7)
	 */
	record Settings(Duration escalateAfter, int coordinateDecimalPlaces, Duration fixStaleAfter,
			Duration locationRetention) {

		Settings {
			positive(escalateAfter, "escalate-after");
			if (coordinateDecimalPlaces < 0 || coordinateDecimalPlaces > 6) {
				throw new IllegalArgumentException("home-service.support.sos.*.coordinate-decimal-places is 0 to 6");
			}
			positive(fixStaleAfter, "fix-stale-after");
			positive(locationRetention, "location-retention");
		}

		private static void positive(@Nullable Duration value, String name) {
			if (value == null || !value.isPositive()) {
				throw new IllegalArgumentException("home-service.support.sos.*." + name + " must be positive");
			}
		}

	}

}
