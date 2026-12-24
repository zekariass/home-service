package com.homeservice.api.billing.payment;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Settings of payments, {@code home-service.payments.*} in {@code application.yaml}. There are no
 * defaults in code: every value is configuration, and the API refuses to start without it.
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open questions 2, 3 and 6): {@code intent-lifetime},
 * {@code max-attempts-per-intent} and the methods each market offers are business decisions the
 * design leaves open (§10.1 "with ... expiry", §10.3 "designs must not hardcode a list of
 * methods"); every value configured today is illustrative. {@code webhook-tolerance} and
 * {@code webhook-max-size} are engineering values (the size is illustrative until a real gateway's
 * largest event is known).
 *
 * @param intentLifetime how long after it is created a payment intent expires, when it is not paid
 * @param maxAttemptsPerIntent how many attempts one intent may have
 * @param webhookTolerance how far a webhook's signed timestamp may be from the time it arrives;
 * older or newer ones are rejected as replays
 * @param webhookMaxSize the longest webhook body accepted; a longer one is answered 413 without being
 * read past the limit
 * @param markets the payment methods of each market by market code (for example {@code ET}), each
 * mapped to the gateway that handles it; a market not listed offers no payment method
 */
@ConfigurationProperties("home-service.payments")
public record PaymentProperties(Duration intentLifetime, int maxAttemptsPerIntent, Duration webhookTolerance,
		DataSize webhookMaxSize, Map<String, MarketPayments> markets) {

	private static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	/** A sanity bound on {@code webhook-max-size}: a body is held in memory while it is verified. */
	private static final DataSize MAX_WEBHOOK_SIZE = DataSize.ofMegabytes(1);

	private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	public PaymentProperties {
		positive(intentLifetime, "intent-lifetime");
		if (maxAttemptsPerIntent < 1) {
			throw new IllegalArgumentException("home-service.payments.max-attempts-per-intent must be at least 1");
		}
		positive(webhookTolerance, "webhook-tolerance");
		Objects.requireNonNull(webhookMaxSize, "home-service.payments.webhook-max-size");
		if (webhookMaxSize.toBytes() < 1 || webhookMaxSize.toBytes() > MAX_WEBHOOK_SIZE.toBytes()) {
			throw new IllegalArgumentException(
					"home-service.payments.webhook-max-size must be between 1B and " + MAX_WEBHOOK_SIZE);
		}
		// An empty map ("markets: {}") binds as absent: no market offers a payment method.
		markets = Objects.requireNonNullElse(markets, Map.of());
		Map<String, MarketPayments> copy = new LinkedHashMap<>();
		markets.forEach((code, market) -> {
			if (!MARKET_CODE.matcher(code).matches()) {
				throw new IllegalArgumentException("home-service.payments.markets: '" + code + "' is not a market code");
			}
			copy.put(code, Objects.requireNonNull(market, "home-service.payments.markets." + code));
		});
		markets = Map.copyOf(copy);
	}

	/**
	 * One market's payment methods.
	 * @param methods each method code (for example {@code telebirr}) and the ID of the gateway that
	 * handles it (for example {@code chapa})
	 */
	public record MarketPayments(Map<String, String> methods) {

		public MarketPayments {
			Objects.requireNonNull(methods, "methods");
			methods.forEach((method, gateway) -> {
				if (!CODE.matcher(method).matches() || gateway == null || !CODE.matcher(gateway).matches()) {
					throw new IllegalArgumentException("home-service.payments.markets.*.methods: '" + method + ": "
							+ gateway + "' must be lower-case codes");
				}
			});
			methods = Map.copyOf(methods);
		}

	}

	private static void positive(Duration value, String name) {
		Objects.requireNonNull(value, "home-service.payments." + name);
		if (!value.isPositive()) {
			throw new IllegalArgumentException("home-service.payments." + name + " must be positive");
		}
	}

}
