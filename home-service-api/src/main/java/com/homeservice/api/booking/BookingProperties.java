package com.homeservice.api.booking;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of booking, {@code home-service.booking.*} in {@code application.yaml}. No defaults in
 * code: every value is configuration.
 * <p>
 * OPEN-QUESTION (P1.A0-C, Q6 and Q7): the payment window and the SLA targets are configured by
 * Admin (Design §6.2, §8.3), but no configuration screen exists yet. Placeholder: named values per
 * market here, ILLUSTRATIVE (the examples of Design §8.3). OPEN-QUESTION (P1.A1, Q-A1-3): which pay
 * book an offer is priced against is not settled. Placeholder: one ILLUSTRATIVE key.
 *
 * @param payBookKey the pay book whose version in force an offer version records (Design §5.6)
 * @param markets the settings of each market that takes requests, by market code
 */
@ConfigurationProperties("home-service.booking")
record BookingProperties(String payBookKey, Map<String, Market> markets) {

	BookingProperties {
		Objects.requireNonNull(payBookKey, "home-service.booking.pay-book-key");
		markets = Map.copyOf(Objects.requireNonNull(markets, "home-service.booking.markets"));
	}

	/**
	 * One market's settings.
	 *
	 * @param paymentWindow how long a sent offer version can be accepted (and paid) after it is sent
	 * @param firstResponseSla the first response to a new request, in business time
	 * @param quoteSla the offer due on a request, from its submission, in business time
	 */
	record Market(Duration paymentWindow, Duration firstResponseSla, Duration quoteSla) {

		Market {
			positive(paymentWindow, "payment-window");
			positive(firstResponseSla, "first-response-sla");
			positive(quoteSla, "quote-sla");
		}

		private static void positive(Duration value, String name) {
			Objects.requireNonNull(value, "home-service.booking.markets.*." + name);
			if (!value.isPositive()) {
				throw new IllegalArgumentException("home-service.booking.markets.*." + name + " must be positive");
			}
		}

	}

	/**
	 * The settings of a market.
	 * @throws IllegalStateException if the market has none: it is not configured to take requests
	 */
	Market market(String code) {
		Market market = this.markets.get(code);
		if (market == null) {
			throw new IllegalStateException("home-service.booking.markets." + code + " is not configured");
		}
		return market;
	}

}
