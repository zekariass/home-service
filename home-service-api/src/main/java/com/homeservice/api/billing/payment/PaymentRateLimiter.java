package com.homeservice.api.billing.payment;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import io.micrometer.core.instrument.Metrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.PaymentGatewayUnavailableException;
import com.homeservice.api.billing.PaymentRequestsThrottledException;

/**
 * The checkout's and payment links' request limits (contract billing.yaml, "PAYMENT-LINK TOKEN" and
 * "CONFIGURATION"), and the bound on verify calls per attempt: fixed-window counters in Redis (Design
 * §15.1), as identity's code-request limits. The window comes from the application {@code Clock}, so
 * tests control it; Redis expiry only cleans up old counters.
 * <p>
 * Every key holds a keyed pseudonym of what it counts ({@link PaymentSecrets.Purpose#RATE_LIMIT}),
 * never a client address, a customer ID or a token. If Redis is unreachable, a limited request is
 * refused with 503 rather than let through unlimited (the {@value #UNAVAILABLE_METRIC} counter goes
 * up); a verify request is then simply not asked for, since the attempt's own timer still runs.
 */
@Component
public class PaymentRateLimiter {

	static final String KEY_PREFIX = "billing:checkout:";

	static final String UNAVAILABLE_METRIC = "billing.rate.limiter.unavailable";

	private static final Duration MINUTE = Duration.ofMinutes(1);

	private static final Logger log = LoggerFactory.getLogger(PaymentRateLimiter.class);

	/** Increments the counter, and starts its expiry when it was just created, atomically. */
	private static final RedisScript<Long> INCREMENT = RedisScript.of("""
			local count = redis.call('INCR', KEYS[1])
			if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
			return count""", Long.class);

	/** What is counted, each per minute. */
	public enum Limit {

		/** Payment-link requests per client IP address. */
		CLIENT_IP("ip"),
		/** Payment-link requests per link (counted by the token's pseudonym, before any lookup). */
		PAYMENT_LINK("link"),
		/** Lookups of unknown payment-link tokens, across all clients. */
		UNKNOWN_PAYMENT_LINKS("unknown"),
		/** Checkout requests per signed-in customer. */
		CUSTOMER("customer");

		private final String key;

		Limit(String key) {
			this.key = key;
		}

	}

	private final StringRedisTemplate redis;

	private final PaymentSecrets secrets;

	private final PaymentProperties properties;

	private final Clock clock;

	PaymentRateLimiter(StringRedisTemplate redis, PaymentSecrets secrets, PaymentProperties properties, Clock clock) {
		this.redis = redis;
		this.secrets = secrets;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Counts one request.
	 * @param subject what is counted: an address, a customer ID or a token; only its pseudonym is kept
	 * @throws PaymentRequestsThrottledException (429) if the subject has used up the current window
	 * @throws PaymentGatewayUnavailableException (503) if the counter cannot be reached
	 */
	public void acquire(Limit limit, String subject) {
		int max = switch (limit) {
			case CLIENT_IP -> this.properties.links().requestsPerMinutePerClientIp();
			case PAYMENT_LINK -> this.properties.links().requestsPerMinutePerLink();
			case UNKNOWN_PAYMENT_LINKS -> this.properties.links().unknownLookupsPerMinute();
			case CUSTOMER -> this.properties.checkout().customerRequestsPerMinute();
		};
		Instant now = this.clock.instant();
		long windowMillis = MINUTE.toMillis();
		long window = Math.floorDiv(now.toEpochMilli(), windowMillis);
		String counted = (limit == Limit.CLIENT_IP) ? clientKey(subject) : subject;
		String key = KEY_PREFIX + limit.key + ":" + pseudonym(limit.key + ":" + counted) + ":" + window;
		Long count;
		try {
			count = this.redis.execute(INCREMENT, List.of(key), Long.toString(2 * windowMillis));
		}
		catch (DataAccessException ex) {
			Metrics.counter(UNAVAILABLE_METRIC).increment();
			log.error("The checkout rate limiter cannot reach Redis ({}): refusing the request",
					ex.getClass().getSimpleName());
			throw PaymentGatewayUnavailableException.checkoutUnavailable("The checkout rate limiter is unavailable", ex);
		}
		if (count == null || count > max) {
			Duration retryAfter = Duration.between(now, Instant.ofEpochMilli((window + 1) * windowMillis));
			throw new PaymentRequestsThrottledException("limit " + limit, retryAfter);
		}
	}

	/**
	 * Whether a verify call for the attempt may be asked for now: at most one per
	 * {@code checkout.verify-interval} per attempt, whatever asks (polls and returns; webhooks and the
	 * attempt's timer ask on their own). A request inside the interval is merged into the one already
	 * asked for. False also when Redis is unreachable.
	 */
	public boolean mayVerify(String attemptId) {
		String key = KEY_PREFIX + "verify:" + attemptId;
		try {
			Boolean first = this.redis.opsForValue()
				.setIfAbsent(key, "1", this.properties.checkout().verifyInterval());
			return Boolean.TRUE.equals(first);
		}
		catch (DataAccessException ex) {
			Metrics.counter(UNAVAILABLE_METRIC).increment();
			log.warn("The checkout verify throttle cannot reach Redis ({}): no verify call asked for",
					ex.getClass().getSimpleName());
			return false;
		}
	}

	private String pseudonym(String value) {
		return HexFormat.of().formatHex(Arrays.copyOf(this.secrets.hmac(PaymentSecrets.Purpose.RATE_LIMIT, value), 16));
	}

	/** The address that is counted: an IPv4 address as is, an IPv6 address by its /64 prefix. */
	static String clientKey(String clientAddress) {
		InetAddress address;
		try {
			address = InetAddress.ofLiteral(clientAddress);
		}
		catch (IllegalArgumentException ex) {
			return clientAddress;
		}
		if (address instanceof Inet6Address) {
			return HexFormat.of().formatHex(Arrays.copyOf(address.getAddress(), 8)) + "::/64";
		}
		return address.getHostAddress();
	}

}
