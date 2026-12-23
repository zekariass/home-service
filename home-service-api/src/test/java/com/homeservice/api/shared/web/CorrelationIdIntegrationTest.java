package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;

@IntegrationTest
class CorrelationIdIntegrationTest {

	private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

	@LocalServerPort
	int port;

	@Test
	void safeCorrelationIdIsEchoed() {
		HttpHeaders headers = health("Order-7f3a-42");

		assertThat(headers.getFirst(CorrelationIdFilter.HEADER)).isEqualTo("Order-7f3a-42");
	}

	@Test
	void missingCorrelationIdIsGenerated() {
		HttpHeaders headers = health(null);

		assertThat(headers.getFirst(CorrelationIdFilter.HEADER)).matches(UUID_PATTERN);
	}

	@ParameterizedTest
	@ValueSource(strings = { "has space", "semi;colon", "under_score", "<script>",
			"a12345678901234567890123456789012345678901234567890123456789012345" })
	void unsafeCorrelationIdIsReplaced(String unsafe) {
		HttpHeaders headers = health(unsafe);

		assertThat(headers.getFirst(CorrelationIdFilter.HEADER)).matches(UUID_PATTERN);
	}

	@Test
	void requestsRejectedBySecurityCarryTheCorrelationId() {
		HttpHeaders headers = client().get()
			.uri("/anything")
			.header(CorrelationIdFilter.HEADER, "denied-request-1")
			.exchange((request, response) -> {
				assertThat(response.getStatusCode().value()).isIn(401, 403);
				return response.getHeaders();
			});

		assertThat(headers.getFirst(CorrelationIdFilter.HEADER)).isEqualTo("denied-request-1");
	}

	private HttpHeaders health(String correlationId) {
		return client().get()
			.uri("/actuator/health")
			.headers(headers -> {
				if (correlationId != null) {
					headers.set(CorrelationIdFilter.HEADER, correlationId);
				}
			})
			.retrieve()
			.toBodilessEntity()
			.getHeaders();
	}

	private RestClient client() {
		return RestClient.create("http://localhost:" + port);
	}

}
