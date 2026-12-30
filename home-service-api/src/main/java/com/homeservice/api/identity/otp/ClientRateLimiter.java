package com.homeservice.api.identity.otp;

import java.net.Inet6Address;
import java.net.InetAddress;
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

import com.homeservice.api.identity.config.IdentityProperties;

/**
 * Per-client limits on code requests (against SMS pumping) and on code verifications (against
 * guessing across many phones), Design §15.1: Redis for rate limiting and OTP throttling. A
 * fixed-window counter in Redis. The window comes from the application {@code Clock}, so tests
 * control it; Redis expiry only cleans up old counters.
 * <p>
 * The client is the address the controller resolves with {@code shared.client.ClientAddresses}
 * (contract identity.yaml, "PER-CLIENT LIMITS"): the TCP peer address, or the visitor's address the
 * website's server forwards in {@code X-Client-IP} with a valid {@code X-Service-Key}
 * ({@code server.forward-headers-strategy} decides whether a trusted proxy's
 * {@code X-Forwarded-For} replaces the peer address; it is off by default). An IPv6 client is
 * counted by its /64 prefix, the block one subscriber usually gets. The key holds a keyed
 * pseudonym of that, never the address.
 * <p>
 * If Redis is unreachable the request is refused with 503 rather than let through unlimited, and
 * the {@value #UNAVAILABLE_METRIC} counter goes up.
 */
@Component
class ClientRateLimiter {

	static final String KEY_PREFIX = "identity:otp:client-";

	static final String UNAVAILABLE_METRIC = "identity.rate.limiter.unavailable";

	private static final Logger log = LoggerFactory.getLogger(ClientRateLimiter.class);

	/** Increments the counter, and starts its expiry when it was just created, atomically. */
	private static final RedisScript<Long> INCREMENT = RedisScript.of("""
			local count = redis.call('INCR', KEYS[1])
			if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
			return count""", Long.class);

	/** What is counted. */
	enum Limit {

		CODE_REQUESTS("sends"), CODE_VERIFICATIONS("verifications");

		private final String key;

		Limit(String key) {
			this.key = key;
		}

	}

	private final StringRedisTemplate redis;

	private final OtpHashing hashing;

	private final IdentityProperties.Otp settings;

	ClientRateLimiter(StringRedisTemplate redis, OtpHashing hashing, IdentityProperties properties) {
		this.redis = redis;
		this.hashing = hashing;
		this.settings = properties.otp();
	}

	/**
	 * Counts one use by the client.
	 * @throws OtpThrottledException (429) if the client has used up the current window
	 * @throws RateLimiterUnavailableException (503) if the counter cannot be reached
	 */
	void acquire(Limit limit, String clientAddress, Instant now) {
		int max = (limit == Limit.CODE_REQUESTS) ? settings.maxSendsPerClient() : settings.maxVerificationsPerClient();
		long windowMillis = ((limit == Limit.CODE_REQUESTS) ? settings.clientSendWindow()
				: settings.clientVerificationWindow()).toMillis();
		long window = Math.floorDiv(now.toEpochMilli(), windowMillis);
		String key = KEY_PREFIX + limit.key + ":" + hashing.pseudonym(clientKey(clientAddress)) + ":" + window;
		Long count;
		try {
			count = redis.execute(INCREMENT, List.of(key), Long.toString(2 * windowMillis));
		}
		catch (DataAccessException ex) {
			Metrics.counter(UNAVAILABLE_METRIC).increment();
			log.error("The OTP rate limiter cannot reach Redis ({}): refusing the request",
					ex.getClass().getSimpleName());
			throw new RateLimiterUnavailableException();
		}
		if (count == null || count > max) {
			Duration retryAfter = Duration.between(now, Instant.ofEpochMilli((window + 1) * windowMillis));
			throw (limit == Limit.CODE_REQUESTS) ? OtpThrottledException.tooManyCodes(retryAfter)
					: OtpThrottledException.tooManyAttempts(retryAfter);
		}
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
