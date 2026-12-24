package com.homeservice.api.identity.otp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.Base64;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.homeservice.api.identity.IdentityTestProperties;
import com.homeservice.api.identity.config.IdentitySecrets;

/** Who counts as one client, and what happens when the counters cannot be reached. */
class ClientRateLimiterTests {

	static final Instant NOW = Instant.parse("2026-12-24T18:00:00Z");

	private final OtpHashing hashing = new OtpHashing(IdentitySecrets.load(null, null,
			Base64.getEncoder().encodeToString("an-obviously-fake-test-hash-key-0003".getBytes()), true));

	@Test
	void anIpv6ClientIsCountedByItsSlash64() {
		assertThat(ClientRateLimiter.clientKey("2001:db8:1:2:aaaa::1"))
			.isEqualTo(ClientRateLimiter.clientKey("2001:db8:1:2:ffff:ffff:ffff:ffff"))
			.isNotEqualTo(ClientRateLimiter.clientKey("2001:db8:1:3::1"));
	}

	@Test
	void anIpv4ClientIsCountedByItsAddress() {
		assertThat(ClientRateLimiter.clientKey("192.0.2.10")).isEqualTo("192.0.2.10")
			.isNotEqualTo(ClientRateLimiter.clientKey("192.0.2.11"));
		assertThat(ClientRateLimiter.clientKey("not an address")).isEqualTo("not an address");
	}

	@Test
	void eachLimitAnswers429WithItsOwnMessageOnceUsedUp() {
		ClientRateLimiter limiter = limiter(mock(StringRedisTemplate.class, invocation -> 1_000_000L));

		assertThatExceptionOfType(OtpThrottledException.class)
			.isThrownBy(() -> limiter.acquire(ClientRateLimiter.Limit.CODE_REQUESTS, "192.0.2.10", NOW))
			.satisfies(ex -> assertThat(ex.getBody().getDetail()).isEqualTo("Too many codes were requested. Try again later."));
		assertThatExceptionOfType(OtpThrottledException.class)
			.isThrownBy(() -> limiter.acquire(ClientRateLimiter.Limit.CODE_VERIFICATIONS, "192.0.2.10", NOW))
			.satisfies(ex -> assertThat(ex.getBody().getDetail()).isEqualTo("Too many codes were tried. Try again later."));
	}

	@Test
	void anUnreachableRedisRefusesTheRequestAndIsCounted() {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		Metrics.addRegistry(registry);
		try {
			ClientRateLimiter limiter = limiter(mock(StringRedisTemplate.class, invocation -> {
				throw new RedisConnectionFailureException("Redis is down (test)");
			}));

			assertThatExceptionOfType(RateLimiterUnavailableException.class)
				.isThrownBy(() -> limiter.acquire(ClientRateLimiter.Limit.CODE_VERIFICATIONS, "192.0.2.10", NOW));
			assertThat(registry.counter(ClientRateLimiter.UNAVAILABLE_METRIC).count()).isEqualTo(1);
		}
		finally {
			Metrics.removeRegistry(registry);
		}
	}

	private ClientRateLimiter limiter(StringRedisTemplate redis) {
		return new ClientRateLimiter(redis, hashing, IdentityTestProperties.defaults());
	}

}
