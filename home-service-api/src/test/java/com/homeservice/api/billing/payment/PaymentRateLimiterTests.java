package com.homeservice.api.billing.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.util.unit.DataSize;

import com.homeservice.api.billing.PaymentGatewayUnavailableException;

/**
 * When the rate-limit counters cannot be reached the request is refused (fail closed) with a 503
 * that says the API's payments are briefly unavailable, not that the payment provider did not
 * answer, and the refusal is logged.
 */
@ExtendWith(OutputCaptureExtension.class)
class PaymentRateLimiterTests {

	@Test
	void anUnreachableRedisIsA503ThatDoesNotBlameThePaymentProvider(CapturedOutput output) {
		// Nothing listens on port 1: every command fails at once.
		LettuceConnectionFactory unreachable = new LettuceConnectionFactory(
				new RedisStandaloneConfiguration("127.0.0.1", 1));
		unreachable.afterPropertiesSet();
		unreachable.start();
		try {
			PaymentProperties properties = new PaymentProperties(Duration.ofHours(24), 10, Duration.ofMinutes(5),
					DataSize.ofKilobytes(64), Map.of(), PaymentPropertiesTests.CHECKOUT, PaymentPropertiesTests.LINKS);
			PaymentSecrets secrets = PaymentSecrets.load(
					new PaymentSecretsProperties(null, null, null, null, null, null, true), properties, false);
			PaymentRateLimiter limiter = new PaymentRateLimiter(new StringRedisTemplate(unreachable), secrets,
					properties, Clock.systemUTC());

			assertThatThrownBy(() -> limiter.acquire(PaymentRateLimiter.Limit.CLIENT_IP, "192.0.2.10"))
				.isInstanceOfSatisfying(PaymentGatewayUnavailableException.class, unavailable -> {
					assertThat(unavailable.getBody().getType()).hasToString(PaymentGatewayUnavailableException.TYPE);
					assertThat(unavailable.getBody().getDetail()).contains("briefly unavailable")
						.doesNotContain("provider");
					assertThat(unavailable.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
				});
			assertThat(output).contains("Answering 503: The checkout rate limiter is unavailable");
			// The client's address is never logged.
			assertThat(output).doesNotContain("192.0.2.10");
		}
		finally {
			unreachable.destroy();
		}
	}

	@Test
	void aGatewayWithoutAnAnswerIsA503ThatSaysSoAndIsLogged(CapturedOutput output) {
		PaymentGatewayUnavailableException unavailable = new PaymentGatewayUnavailableException(
				"Gateway example did not start attempt 01a2a257-0000-7000-8000-000000000001",
				new IllegalStateException("timeout"));

		assertThat(unavailable.getBody().getDetail()).contains("payment provider did not answer");
		assertThat(output).contains("Answering 503: Gateway example did not start attempt");
	}

}
