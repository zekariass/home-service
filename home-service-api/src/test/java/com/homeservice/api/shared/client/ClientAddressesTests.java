package com.homeservice.api.shared.client;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * {@code X-Client-IP} is trusted only with a valid {@code X-Service-Key}; X-Forwarded-For never
 * (contract shared.yaml, {@code ClientIp}).
 */
class ClientAddressesTests {

	static final String WEBSITE_KEY = "test-website-service-key-not-a-secret-00003";

	final ClientAddresses addresses = new ClientAddresses(
			WebsiteServerKeys.load(new WebsiteServerProperties(WebsiteServerKeysTests.sha256(WEBSITE_KEY), null), false));

	@Test
	void theForwardedAddressIsTrustedOnlyWithAValidServiceKey() {
		assertThat(this.addresses.of(request(WEBSITE_KEY), "192.0.2.10")).isEqualTo("192.0.2.10");
		assertThat(this.addresses.of(request(WEBSITE_KEY), "2001:db8::10")).isEqualTo("2001:db8::10");
		assertThat(this.addresses.of(request("test-website-service-key-wrong"), "192.0.2.10")).isEqualTo("203.0.113.7");
		assertThat(this.addresses.of(request(null), "192.0.2.10")).isEqualTo("203.0.113.7");
		// Not an address: the connection's address, even with the key.
		assertThat(this.addresses.of(request(WEBSITE_KEY), "example.test")).isEqualTo("203.0.113.7");
		assertThat(this.addresses.of(request(WEBSITE_KEY), "")).isEqualTo("203.0.113.7");
		assertThat(this.addresses.of(request(WEBSITE_KEY), "1".repeat(46))).isEqualTo("203.0.113.7");
		assertThat(this.addresses.of(request(WEBSITE_KEY), null)).isEqualTo("203.0.113.7");
	}

	@Test
	void xForwardedForIsNeverRead() {
		MockHttpServletRequest request = request(WEBSITE_KEY);
		request.addHeader("X-Forwarded-For", "192.0.2.99");
		request.addHeader("Forwarded", "for=192.0.2.98");

		assertThat(this.addresses.of(request, null)).isEqualTo("203.0.113.7");
	}

	private static MockHttpServletRequest request(@Nullable String serviceKey) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/otp/challenges");
		request.setRemoteAddr("203.0.113.7");
		if (serviceKey != null) {
			request.addHeader(ClientAddresses.SERVICE_KEY, serviceKey);
		}
		return request;
	}

}
