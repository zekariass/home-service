package com.homeservice.api.catalogue.web;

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
 * The catalogue endpoints answer exactly as {@code contracts/openapi/modules/catalogue.yaml} says:
 * the documented status, media type and headers, and a body that matches the documented schema
 * (no missing and no undocumented fields). The documented examples match their schemas too.
 */
@IntegrationTest
class CatalogueContractIntegrationTest {

	@LocalServerPort
	int port;

	private final OpenApiContract contract = OpenApiContract.load();

	@ParameterizedTest(name = "{0} {1} -> {3}")
	@CsvSource({ "/api/v1/markets/{code}/catalogue/categories, /api/v1/markets/ET/catalogue/categories, , 200",
			"/api/v1/markets/{code}/catalogue/categories, /api/v1/markets/UG/catalogue/categories, , 404",
			"/api/v1/markets/{code}/catalogue/services, /api/v1/markets/ET/catalogue/services, , 200",
			"/api/v1/markets/{code}/catalogue/services, /api/v1/markets/ET/catalogue/services?category=cleaning&zoneId=01a2a7ec-220b-7d81-a9ce-c1ff83b759d3, , 200",
			"/api/v1/markets/{code}/catalogue/services, /api/v1/markets/ET/catalogue/services?zoneId=not-a-uuid, , 400",
			"/api/v1/markets/{code}/catalogue/services, /api/v1/markets/ZZ/catalogue/services, , 404",
			"/api/v1/markets/{code}/catalogue/services/{serviceCode}, /api/v1/markets/ET/catalogue/services/house-cleaning, , 200",
			"/api/v1/markets/{code}/catalogue/services/{serviceCode}, /api/v1/markets/ET/catalogue/services/no-such-service, , 404",
			"/api/v1/markets/{code}/catalogue/services/{serviceCode}/form, /api/v1/markets/ET/catalogue/services/house-cleaning/form, , 200",
			"/api/v1/markets/{code}/catalogue/services/{serviceCode}/form, /api/v1/markets/ET/catalogue/services/no-such-service/form, , 404" })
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
	@CsvSource({ "/api/v1/markets/{code}/catalogue/categories, 200", "/api/v1/markets/{code}/catalogue/services, 200", "/api/v1/markets/{code}/catalogue/services/{serviceCode}, 200", "/api/v1/markets/{code}/catalogue/services/{serviceCode}/form, 200" })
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
