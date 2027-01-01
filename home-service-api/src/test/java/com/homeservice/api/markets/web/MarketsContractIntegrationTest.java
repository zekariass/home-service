package com.homeservice.api.markets.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;

import tools.jackson.databind.json.JsonMapper;

/**
 * The markets endpoints answer exactly as {@code contracts/openapi/modules/markets.yaml} says:
 * the documented status, media type and headers, and a body that matches the documented schema
 * (no missing and no undocumented fields). The documented examples match their schemas too.
 */
@IntegrationTest
class MarketsContractIntegrationTest {

	@LocalServerPort
	int port;

	private final OpenApiContract contract = OpenApiContract.load();

	@ParameterizedTest(name = "{0} {1} -> {3}")
	@CsvSource({ "/api/v1/markets, /api/v1/markets, , 200", "/api/v1/markets, /api/v1/markets, ZZ, 400",
			"/api/v1/markets/{code}, /api/v1/markets/ET, , 200", "/api/v1/markets/{code}, /api/v1/markets/ZZ, , 404",
			"/api/v1/markets/{code}/cities, /api/v1/markets/ET/cities, , 200",
			"/api/v1/markets/{code}/cities, /api/v1/markets/UG/cities, , 404",
			"/api/v1/markets/{code}/cities/{cityId}/sub-cities, /api/v1/markets/ET/cities/01a2a257-e902-720c-ae6b-21560f08ddbf/sub-cities, , 200",
			"/api/v1/markets/{code}/cities/{cityId}/sub-cities, /api/v1/markets/ET/cities/01a2a257-e903-72f8-b839-5895b816ef90/sub-cities, , 404",
			"/api/v1/markets/{code}/cities/{cityId}/sub-cities, /api/v1/markets/ET/cities/not-a-uuid/sub-cities, , 400",
			"/api/v1/markets/{code}/coverage, /api/v1/markets/ET/coverage?latitude=8.995&longitude=38.8, , 200",
			"/api/v1/markets/{code}/coverage, /api/v1/markets/ET/coverage?latitude=9.1&longitude=38.6, , 200",
			"/api/v1/markets/{code}/coverage, /api/v1/markets/ET/coverage?latitude=91&longitude=38.8, , 400",
			"/api/v1/markets/{code}/coverage, /api/v1/markets/UG/coverage?latitude=0.35&longitude=32.58, , 404",
			"/api/v1/markets/{code}/address-schema, /api/v1/markets/ET/address-schema, , 200",
			"/api/v1/markets/{code}/address-schema, /api/v1/markets/UG/address-schema, , 404",
			"/api/v1/markets/{code}/id-types, /api/v1/markets/ET/id-types, , 200",
			"/api/v1/markets/{code}/id-types, /api/v1/markets/UG/id-types, , 404",
			"/api/v1/markets/{code}/legal-documents/{type}, /api/v1/markets/ET/legal-documents/terms?language=en, , 404",
			"/api/v1/markets/{code}/legal-documents/{type}, /api/v1/markets/ET/legal-documents/terms, , 400",
			"/api/v1/admin/markets/{code}/cities, /api/v1/admin/markets/ET/cities, , 401",
			"/api/v1/admin/markets/{code}/cities/{cityId}/sub-cities, /api/v1/admin/markets/ET/cities/01a2a257-e902-720c-ae6b-21560f08ddbf/sub-cities, , 401",
			"/api/v1/admin/markets/{code}/coverage-zones, /api/v1/admin/markets/ET/coverage-zones, , 401",
			"/api/v1/admin/go-live-requests, /api/v1/admin/go-live-requests, , 401" })
	void responsesMatchTheContract(String contractPath, String requestPath, @Nullable String market, int status) {
		OpenApiContract.Response documented = contract.response("GET", contractPath, status);

		Actual actual = get(requestPath, market);

		assertThat(actual.status()).isEqualTo(status);
		assertThat(documented.mediaTypes()).containsExactly(actual.contentType());
		assertThat(documented.headers()).allSatisfy(header -> assertThat(actual.headers().getFirst(header)).isNotNull());
		Object body = JsonMapper.shared().readValue(actual.body(), Object.class);
		assertThat(contract.violations(body, documented.schema(actual.contentType()))).isEmpty();
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "/api/v1/markets, 200", "/api/v1/markets/{code}, 200", "/api/v1/markets/{code}, 404",
			"/api/v1/markets/{code}/cities, 200", "/api/v1/markets/{code}/cities, 400",
			"/api/v1/markets/{code}/cities/{cityId}/sub-cities, 200", "/api/v1/markets/{code}/coverage, 200",
			"/api/v1/markets/{code}/address-schema, 200", "/api/v1/markets/{code}/id-types, 200",
			"/api/v1/markets/{code}/legal-documents/{type}, 200" })
	void documentedExamplesMatchTheirSchemas(String contractPath, int status) {
		OpenApiContract.Response documented = contract.response("GET", contractPath, status);
		String mediaType = documented.mediaTypes().iterator().next();

		assertThat(documented.example(mediaType)).isNotNull();
		assertThat(contract.violations(documented.example(mediaType), documented.schema(mediaType))).isEmpty();
	}

	private Actual get(String path, @Nullable String market) {
		return RestClient.create("http://localhost:" + port)
			.get()
			.uri(path)
			.headers(headers -> {
				if (market != null) {
					headers.set("X-Market", market);
				}
			})
			.exchange((request, response) -> new Actual(response.getStatusCode().value(),
					String.valueOf(response.getHeaders().getContentType()), response.getHeaders(),
					new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
	}

	record Actual(int status, String contentType, HttpHeaders headers, String body) {
	}

}
