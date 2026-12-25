package com.homeservice.api.billing.payment.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;

import com.homeservice.api.billing.payment.PaymentProperties;
import com.homeservice.api.billing.payment.PaymentSecrets;
import com.homeservice.api.billing.payment.PaymentSecretsProperties;

/**
 * {@code X-Client-IP} is trusted only with a valid {@code X-Service-Key}; X-Forwarded-For never
 * (contract billing.yaml, "PAYMENT-LINK TOKEN").
 */
class ClientAddressesTests {

	static final String WEBSITE_KEY = "test-website-service-key-not-a-secret-00003";

	final ClientAddresses addresses = new ClientAddresses(PaymentSecrets.load(
			new PaymentSecretsProperties("k-test",
					Base64.getEncoder().encodeToString("test-payment-token-key-not-a-secret-0003".getBytes(StandardCharsets.UTF_8)),
					null, null, sha256(WEBSITE_KEY), null, false),
			new PaymentProperties(Duration.ofHours(24), 10, Duration.ofMinutes(5), DataSize.ofKilobytes(64), Map.of(),
					new PaymentProperties.Checkout(Duration.ofMinutes(30), 5, 60, Duration.ofSeconds(5),
							Duration.ofSeconds(30), Duration.ofHours(24), Duration.ofSeconds(30)),
					new PaymentProperties.Links(Duration.ofHours(72), 5, 6, 2, Duration.ofHours(24), 30, 600, 100,
							URI.create("https://www.example.test"))),
			false));

	@Test
	void theForwardedAddressIsTrustedOnlyWithAValidServiceKey() {
		assertThat(this.addresses.of(request(WEBSITE_KEY), "192.0.2.10")).isEqualTo("192.0.2.10");
		assertThat(this.addresses.of(request(WEBSITE_KEY), "2001:db8::10")).isEqualTo("2001:db8::10");
		assertThat(this.addresses.of(request("test-website-service-key-wrong"), "192.0.2.10")).isEqualTo("203.0.113.7");
		assertThat(this.addresses.of(request(null), "192.0.2.10")).isEqualTo("203.0.113.7");
		// Not an address: the connection's address, even with the key.
		assertThat(this.addresses.of(request(WEBSITE_KEY), "example.test")).isEqualTo("203.0.113.7");
		assertThat(this.addresses.of(request(WEBSITE_KEY), null)).isEqualTo("203.0.113.7");
	}

	@Test
	void xForwardedForIsNeverRead() {
		MockHttpServletRequest request = request(null);
		request.addHeader("X-Forwarded-For", "192.0.2.99");
		request.addHeader("Forwarded", "for=192.0.2.98");

		assertThat(this.addresses.of(request, null)).isEqualTo("203.0.113.7");
	}

	private static MockHttpServletRequest request(String serviceKey) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/payment-links/checkout");
		request.setRemoteAddr("203.0.113.7");
		if (serviceKey != null) {
			request.addHeader(ClientAddresses.SERVICE_KEY, serviceKey);
		}
		return request;
	}

	private static String sha256(String value) {
		try {
			return java.util.HexFormat.of()
				.formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
