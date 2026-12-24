package com.homeservice.api.identity.otp;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import com.homeservice.api.identity.config.IdentityProperties;

/**
 * Limits how many codes one client address may request per window, against SMS pumping (Design
 * §15.1: Redis for rate limiting and OTP throttling). A fixed-window counter in Redis. The window
 * comes from the application {@code Clock}, so tests control it; Redis expiry only cleans up old
 * counters. The key holds a keyed pseudonym of the address, never the address.
 * <p>
 * If Redis is unreachable the request fails rather than skipping the limit.
 */
@Component
class ClientSendRateLimiter {

	static final String KEY_PREFIX = "identity:otp:client-sends:";

	/** Increments the counter, and starts its expiry when it was just created, atomically. */
	private static final RedisScript<Long> INCREMENT = RedisScript.of("""
			local count = redis.call('INCR', KEYS[1])
			if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
			return count""", Long.class);

	private final StringRedisTemplate redis;

	private final OtpHashing hashing;

	private final IdentityProperties.Otp settings;

	ClientSendRateLimiter(StringRedisTemplate redis, OtpHashing hashing, IdentityProperties properties) {
		this.redis = redis;
		this.hashing = hashing;
		this.settings = properties.otp();
	}

	/** @throws OtpThrottledException (429) if the address has used up the current window */
	void acquire(String clientAddress, Instant now) {
		long windowMillis = settings.clientSendWindow().toMillis();
		long window = Math.floorDiv(now.toEpochMilli(), windowMillis);
		String key = KEY_PREFIX + hashing.pseudonym(clientAddress) + ":" + window;
		Long count = redis.execute(INCREMENT, List.of(key), Long.toString(2 * windowMillis));
		if (count == null || count > settings.maxSendsPerClient()) {
			Instant windowEnd = Instant.ofEpochMilli((window + 1) * windowMillis);
			throw OtpThrottledException.tooManyCodes(Duration.between(now, windowEnd));
		}
	}

}
