package com.homeservice.api.catalogue.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The public catalogue endpoints over HTTP, through the real security, filters and error
 * handling: status codes, JSON shape, problem details and the correlation header.
 */
@IntegrationTest
class CatalogueControllerIntegrationTest {

	static final String BOLE_ZONE = "01a2a7ec-220b-7d81-a9ce-c1ff83b759d3";

	@LocalServerPort
	int port;

	@Test
	void listsTheActiveCategoriesOfAMarket() {
		Response response = get("/api/v1/markets/ET/catalogue/categories");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.contentType()).isEqualTo(MediaType.APPLICATION_JSON);
		assertThat(response.body()).isEqualTo(Map.of("items", List.of(Map.of("code", "cleaning", "illustrative", true,
				"texts",
				List.of(Map.of("language", "am", "name", "ጽዳት", "description", "ለማሳያ የቀረበ፦ የቤት ጽዳት አገልግሎቶች።"),
						Map.of("language", "en", "name", "Cleaning", "description",
								"Illustrative: home cleaning services."))))));
	}

	@Test
	void listsServicesFilteredByCategoryAndZone() {
		assertThat(serviceCodes("/api/v1/markets/ET/catalogue/services")).contains("house-cleaning");
		assertThat(serviceCodes("/api/v1/markets/ET/catalogue/services?category=cleaning&zoneId=" + BOLE_ZONE))
			.contains("house-cleaning");
		assertThat(serviceCodes("/api/v1/markets/ET/catalogue/services?category=no-such-category")).isEmpty();
		assertThat(serviceCodes("/api/v1/markets/ET/catalogue/services?zoneId=01a2a7ec-2300-7000-8000-000000000000"))
			.isEmpty();
	}

	@Test
	void getsAServiceWithItsVariantsScopeAndZones() {
		Response response = get("/api/v1/markets/ET/catalogue/services/house-cleaning");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body()).containsEntry("code", "house-cleaning")
			.containsEntry("categoryCode", "cleaning")
			.containsEntry("models", List.of("ONE_TIME_VISIT", "RECURRING_PLAN"))
			.containsEntry("illustrative", true)
			.containsKeys("riskTier", "texts", "variants", "inclusions", "exclusions", "zoneIds");
		assertThat(response.body().get("riskTier")).isInstanceOfSatisfying(Map.class,
				tier -> assertThat(tier).containsEntry("code", "standard"));
		assertThat(response.body().get("zoneIds")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
			.contains(BOLE_ZONE);
		assertThat(((List<?>) response.body().get("variants")).stream().map(variant -> (Object) ((Map<?, ?>) variant).get("code")).toList())
			.containsExactly("regular", "deep");
	}

	@Test
	void getsTheFormInEffectOfAService() {
		Response response = get("/api/v1/markets/ET/catalogue/services/house-cleaning/form");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body()).containsEntry("serviceCode", "house-cleaning")
			.containsEntry("version", 1)
			.containsEntry("schemaVersion", 1)
			.containsKeys("versionId", "effectiveFrom", "definition");
		assertThat(response.body().get("definition")).isInstanceOfSatisfying(Map.class,
				definition -> assertThat(definition).containsKeys("questions", "ui"));
	}

	@Test
	void unknownServicesAndInactiveMarketsAreNotFound() {
		Response unknown = get("/api/v1/markets/ET/catalogue/services/no-such-service");
		assertThat(unknown.status()).isEqualTo(404);
		assertThat(unknown.contentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(unknown.correlationId()).isNotBlank();
		assertThat(unknown.body()).containsEntry("status", 404);

		assertThat(get("/api/v1/markets/ET/catalogue/services/no-such-service/form").status()).isEqualTo(404);
		assertThat(get("/api/v1/markets/UG/catalogue/categories").status()).isEqualTo(404);
		assertThat(get("/api/v1/markets/ZZ/catalogue/services/house-cleaning").status()).isEqualTo(404);
	}

	@Test
	void aMalformedZoneIdIsABadRequest() {
		Response response = get("/api/v1/markets/ET/catalogue/services?zoneId=not-a-uuid");

		assertThat(response.status()).isEqualTo(400);
		assertThat(response.contentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
	}

	private List<Object> serviceCodes(String path) {
		Response response = get(path);
		assertThat(response.status()).isEqualTo(200);
		return ((List<?>) response.body().get("items")).stream().map(item -> ((Map<?, ?>) item).get("code")).map(Object.class::cast).toList();
	}

	private Response get(String path) {
		return RestClient.create("http://localhost:" + port)
			.get()
			.uri(path)
			.exchange((request, response) -> new Response(response.getStatusCode().value(),
					response.getHeaders().getContentType(), response.getHeaders().getFirst("X-Correlation-Id"),
					JsonMapper.shared()
						.readValue(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8),
								new TypeReference<Map<String, Object>>() {
								})));
	}

	record Response(int status, MediaType contentType, String correlationId, Map<String, Object> body) {
	}

}
