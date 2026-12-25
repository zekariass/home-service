package com.homeservice.api.billing.payment;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import com.homeservice.api.billing.PaymentCustomerAction;
import com.homeservice.api.billing.PaymentMethodGroup;

/**
 * Settings of payments, {@code home-service.payments.*} in {@code application.yaml}. There are no
 * defaults in code: every value is configuration, and the API refuses to start without it.
 * <p>
 * OPEN-QUESTION (P0.28, https://github.com/zekariass/home-service/pull/41, open questions 2, 3 and 6; P1.D0-C,
 * https://github.com/zekariass/home-service/pull/57, Q3, Q4, Q8, Q9 and Q10): {@code intent-lifetime},
 * {@code max-attempts-per-intent}, the methods each market offers with their groups, names,
 * icons, limits and countdowns, and every value under {@code checkout} and {@code links} that is a
 * business rule are decisions the design leaves open (§10.1 "with ... expiry", §10.3 "designs must
 * not hardcode a list of methods", §10.5); every value configured today is ILLUSTRATIVE. The ones
 * the contract calls API limits (request rates, poll and verify intervals, idempotency retention)
 * are engineering values, illustrative until load-tested. {@code webhook-tolerance} and
 * {@code webhook-max-size} are engineering values.
 *
 * @param intentLifetime how long after it is created a payment intent expires, when it is not paid
 * @param maxAttemptsPerIntent how many attempts one intent may have, payment-link attempts included
 * @param webhookTolerance how far a webhook's signed timestamp may be from the time it arrives;
 * older or newer ones are rejected as replays
 * @param webhookMaxSize the longest webhook body accepted; a longer one is answered 413 without being
 * read past the limit
 * @param markets the payment methods of each market by market code (for example {@code ET}), in
 * display order; a market not listed offers no payment method
 * @param checkout the checkout's limits and intervals (signed-in customers and payment links)
 * @param links payment links
 */
@ConfigurationProperties("home-service.payments")
public record PaymentProperties(Duration intentLifetime, int maxAttemptsPerIntent, Duration webhookTolerance,
		DataSize webhookMaxSize, Map<String, MarketPayments> markets, Checkout checkout, Links links) {

	private static final Pattern MARKET_CODE = Pattern.compile("[A-Z]{2}");

	/** A sanity bound on {@code webhook-max-size}: a body is held in memory while it is verified. */
	private static final DataSize MAX_WEBHOOK_SIZE = DataSize.ofMegabytes(1);

	private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*");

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
		markets = Collections.unmodifiableMap(copy);
		Objects.requireNonNull(checkout, "home-service.payments.checkout");
		Objects.requireNonNull(links, "home-service.payments.links");
		if (links.attemptsPerIntent() >= maxAttemptsPerIntent) {
			// Link attempts alone must never use up an intent: some starts always remain for the payer
			// (contract billing.yaml, "ATTEMPT BUDGETS").
			throw new IllegalArgumentException("home-service.payments.links.attempts-per-intent must be lower than "
					+ "home-service.payments.max-attempts-per-intent");
		}
	}

	/** The method with this code in the market with this code, if the market offers it. */
	public Optional<Method> method(String marketCode, String method) {
		return Optional.ofNullable(this.markets.get(marketCode)).map(market -> market.methods().get(method));
	}

	/**
	 * One market's payment methods.
	 * @param methods each method code (for example {@code telebirr}) and its settings, in display order
	 */
	public record MarketPayments(Map<String, Method> methods) {

		public MarketPayments {
			Objects.requireNonNull(methods, "methods");
			Map<String, Method> copy = new LinkedHashMap<>();
			methods.forEach((code, method) -> {
				if (!CODE.matcher(code).matches()) {
					throw new IllegalArgumentException(
							"home-service.payments.markets.*.methods: '" + code + "' must be a lower-case code");
				}
				copy.put(code, Objects.requireNonNull(method, "home-service.payments.markets.*.methods." + code));
			});
			methods = Collections.unmodifiableMap(copy);
		}

	}

	/**
	 * One payment method of a market (Design §10.2, §10.3, §10.5; contract schema
	 * {@code PaymentMethod}). Amounts are in the market's currency.
	 *
	 * @param gateway the ID of the gateway that handles it (for example {@code chapa}); never shown to
	 * customers
	 * @param group how checkout groups it
	 * @param names its name in each of the market's languages, by language tag
	 * @param iconUrl its logo, a public static image, if it has one
	 * @param customerAction how the customer completes an attempt with it
	 * @param requiresPhoneNumber whether an attempt must name the phone number the gateway prompts
	 * @param customerActionTimeout for an {@code APPROVE_ON_PHONE} method, the countdown the client
	 * shows; absent for {@code REDIRECT}
	 * @param minimumAmount the smallest amount it takes, if the market sets one
	 * @param maximumAmount the largest amount it takes, if the market sets one
	 */
	public record Method(String gateway, PaymentMethodGroup group, Map<String, String> names, @Nullable URI iconUrl,
			PaymentCustomerAction customerAction, Boolean requiresPhoneNumber, @Nullable Duration customerActionTimeout,
			@Nullable BigDecimal minimumAmount, @Nullable BigDecimal maximumAmount) {

		public Method {
			if (gateway == null || !CODE.matcher(gateway).matches()) {
				throw new IllegalArgumentException(
						"home-service.payments.markets.*.methods.*.gateway must be a lower-case code");
			}
			Objects.requireNonNull(group, "home-service.payments.markets.*.methods.*.group");
			Objects.requireNonNull(customerAction, "home-service.payments.markets.*.methods.*.customer-action");
			Objects.requireNonNull(requiresPhoneNumber,
					"home-service.payments.markets.*.methods.*.requires-phone-number");
			if (names == null || names.isEmpty()) {
				throw new IllegalArgumentException(
						"home-service.payments.markets.*.methods.*.names needs at least one language");
			}
			names.forEach((language, name) -> {
				if (!LANGUAGE.matcher(language).matches() || name == null || name.isBlank()) {
					throw new IllegalArgumentException("home-service.payments.markets.*.methods.*.names: '" + language
							+ "' needs a language tag and a name");
				}
			});
			names = Collections.unmodifiableMap(new LinkedHashMap<>(names));
			if ((customerAction == PaymentCustomerAction.APPROVE_ON_PHONE) != (customerActionTimeout != null)) {
				throw new IllegalArgumentException("home-service.payments.markets.*.methods.*.customer-action-timeout is "
						+ "set for APPROVE_ON_PHONE methods only, and required for them");
			}
			if (customerActionTimeout != null && customerActionTimeout.toSeconds() < 1) {
				throw new IllegalArgumentException(
						"home-service.payments.markets.*.methods.*.customer-action-timeout must be at least 1s");
			}
			if (minimumAmount != null && minimumAmount.signum() <= 0
					|| maximumAmount != null && maximumAmount.signum() <= 0
					|| minimumAmount != null && maximumAmount != null && minimumAmount.compareTo(maximumAmount) > 0) {
				throw new IllegalArgumentException("home-service.payments.markets.*.methods.*: the minimum and maximum "
						+ "amounts are positive, and the minimum is at most the maximum");
			}
		}

		/** Whether it takes this amount (in the market's currency): within its minimum and maximum. */
		public boolean takes(BigDecimal amount) {
			return (this.minimumAmount == null || amount.compareTo(this.minimumAmount) >= 0)
					&& (this.maximumAmount == null || amount.compareTo(this.maximumAmount) <= 0);
		}

	}

	/**
	 * The checkout's limits and intervals (contract {@code billing.yaml}, "CONFIGURATION").
	 *
	 * @param attemptNotFoundGrace how long after the customer's countdown ends (or the attempt
	 * starts, without one) the gateway may still have no record of an attempt before it is ended
	 * ({@code attemptNotFoundGraceMinutes}, Q9)
	 * @param promptsPerPhoneNumberPerHour how many attempts may prompt one phone number in an hour
	 * (Q9, Q10)
	 * @param customerRequestsPerMinute how many checkout requests one signed-in customer may make in
	 * a minute (API limit)
	 * @param pollAfter how long clients wait before polling an attempt again (API limit)
	 * @param verifyInterval at most one verify call that a poll or a return asks for runs per attempt
	 * in this interval (API limit)
	 * @param idempotencyKeyRetention how long an Idempotency-Key answers with its first result (API
	 * limit)
	 * @param requestLease how long a request holding an Idempotency-Key is taken to be still handled,
	 * so a repeat meanwhile is answered 409 {@code idempotency-request-in-progress} (engineering)
	 */
	public record Checkout(Duration attemptNotFoundGrace, int promptsPerPhoneNumberPerHour,
			int customerRequestsPerMinute, Duration pollAfter, Duration verifyInterval,
			Duration idempotencyKeyRetention, Duration requestLease) {

		public Checkout {
			positive(attemptNotFoundGrace, "checkout.attempt-not-found-grace");
			atLeastOne(promptsPerPhoneNumberPerHour, "checkout.prompts-per-phone-number-per-hour");
			atLeastOne(customerRequestsPerMinute, "checkout.customer-requests-per-minute");
			positive(pollAfter, "checkout.poll-after");
			if (pollAfter.toSeconds() < 1) {
				throw new IllegalArgumentException("home-service.payments.checkout.poll-after must be at least 1s");
			}
			positive(verifyInterval, "checkout.verify-interval");
			positive(idempotencyKeyRetention, "checkout.idempotency-key-retention");
			positive(requestLease, "checkout.request-lease");
		}

	}

	/**
	 * Payment links (contract {@code billing.yaml}, "PAYMENT-LINK TOKEN" and "ATTEMPT BUDGETS").
	 *
	 * @param lifetime how long after it is created a link expires ({@code paymentLinkLifetimeHours}, Q3)
	 * @param attemptsPerLink how many attempts one link may start ({@code attemptsPerPaymentLink}, Q9)
	 * @param attemptsPerIntent how many attempts all links of an invoice together may start on one
	 * intent ({@code linkAttemptsPerIntent}, Q9); lower than {@code max-attempts-per-intent}
	 * @param distinctPhoneNumbersPerLink how many different phone numbers one link may prompt (Q9, Q10)
	 * @param attemptReadableAfterEnd how long after a link expires or is revoked the attempts started
	 * through it can still be read, status only ({@code paymentLinkAttemptReadableHours})
	 * @param requestsPerMinutePerLink requests per minute naming one link, from any address (API limit)
	 * @param requestsPerMinutePerClientIp requests per minute from one client address (an IPv6 /64), to
	 * any link (API limit). Set high: many customers share one address behind a mobile carrier's NAT
	 * (contract billing.yaml, "RATE LIMITS")
	 * @param unknownLookupsPerMinute lookups of tokens no link has, per minute, across all clients
	 * (API limit)
	 * @param websiteBaseUrl the website's base URL; a link is {@code <websiteBaseUrl>/pay/<token>}.
	 * Required in staging and production ({@code PaymentSecrets})
	 */
	public record Links(Duration lifetime, int attemptsPerLink, int attemptsPerIntent, int distinctPhoneNumbersPerLink,
			Duration attemptReadableAfterEnd, int requestsPerMinutePerLink, int requestsPerMinutePerClientIp,
			int unknownLookupsPerMinute,
			@Nullable URI websiteBaseUrl) {

		public Links {
			positive(lifetime, "links.lifetime");
			atLeastOne(attemptsPerLink, "links.attempts-per-link");
			atLeastOne(attemptsPerIntent, "links.attempts-per-intent");
			atLeastOne(distinctPhoneNumbersPerLink, "links.distinct-phone-numbers-per-link");
			positive(attemptReadableAfterEnd, "links.attempt-readable-after-end");
			atLeastOne(requestsPerMinutePerLink, "links.requests-per-minute-per-link");
			atLeastOne(requestsPerMinutePerClientIp, "links.requests-per-minute-per-client-ip");
			atLeastOne(unknownLookupsPerMinute, "links.unknown-lookups-per-minute");
			if (websiteBaseUrl != null && websiteBaseUrl.toString().isEmpty()) {
				websiteBaseUrl = null;
			}
			if (websiteBaseUrl != null && (!websiteBaseUrl.isAbsolute() || websiteBaseUrl.getRawQuery() != null
					|| websiteBaseUrl.getRawFragment() != null
					|| !("https".equals(websiteBaseUrl.getScheme()) || "http".equals(websiteBaseUrl.getScheme())))) {
				throw new IllegalArgumentException(
						"home-service.payments.links.website-base-url must be an absolute http(s) URL without a query");
			}
		}

	}

	private static void positive(@Nullable Duration value, String name) {
		Objects.requireNonNull(value, "home-service.payments." + name);
		if (!value.isPositive()) {
			throw new IllegalArgumentException("home-service.payments." + name + " must be positive");
		}
	}

	private static void atLeastOne(int value, String name) {
		if (value < 1) {
			throw new IllegalArgumentException("home-service.payments." + name + " must be at least 1");
		}
	}

}
