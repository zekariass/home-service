package com.homeservice.api.catalogue.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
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
		assertThat(response.body()).isEqualTo(json("""
				{
					"code": "house-cleaning",
					"categoryCode": "cleaning",
					"riskTier": {
						"code": "standard",
						"names": [
							{
								"language": "am",
								"name": "መደበኛ"
							},
							{
								"language": "en",
								"name": "Standard"
							}
						]
					},
					"models": [
						"ONE_TIME_VISIT",
						"RECURRING_PLAN"
					],
					"illustrative": true,
					"texts": [
						{
							"language": "am",
							"name": "የቤት ጽዳት",
							"description": "ለማሳያ የቀረበ አገልግሎት፦ የቤት መደበኛ እና ጥልቅ ጽዳት።"
						},
						{
							"language": "en",
							"name": "House cleaning",
							"description": "Illustrative sample service: regular and deep cleaning of a home."
						}
					],
					"variants": [
						{
							"code": "regular",
							"texts": [
								{
									"language": "am",
									"name": "መደበኛ ጽዳት",
									"description": "የመረጧቸውን ክፍሎች መደበኛ ጽዳት።"
								},
								{
									"language": "en",
									"name": "Regular cleaning",
									"description": "Routine cleaning of the rooms you choose."
								}
							],
							"inclusions": [],
							"exclusions": []
						},
						{
							"code": "deep",
							"texts": [
								{
									"language": "am",
									"name": "ጥልቅ ጽዳት",
									"description": "የቁም ሳጥኖችንና የቤት ዕቃዎችን ውስጥ ጨምሮ ጥልቅ ጽዳት።"
								},
								{
									"language": "en",
									"name": "Deep cleaning",
									"description": "A thorough clean, including inside cupboards and appliances."
								}
							],
							"inclusions": [
								{
									"code": "inside-cupboards",
									"names": [
										{
											"language": "am",
											"name": "የቁም ሳጥኖችና የቤት ዕቃዎች ውስጥ"
										},
										{
											"language": "en",
											"name": "Inside cupboards and appliances"
										}
									]
								}
							],
							"exclusions": []
						}
					],
					"inclusions": [
						{
							"code": "dusting",
							"names": [
								{
									"language": "am",
									"name": "አቧራ ማራገፍና ገጽታዎችን መወልወል"
								},
								{
									"language": "en",
									"name": "Dusting and wiping of surfaces"
								}
							]
						},
						{
							"code": "floors",
							"names": [
								{
									"language": "am",
									"name": "ወለል መጥረግና መወልወል"
								},
								{
									"language": "en",
									"name": "Sweeping and mopping floors"
								}
							]
						},
						{
							"code": "kitchen-and-bathrooms",
							"names": [
								{
									"language": "am",
									"name": "ኩሽናና መታጠቢያ ቤቶችን ማጽዳት"
								},
								{
									"language": "en",
									"name": "Cleaning the kitchen and bathrooms"
								}
							]
						}
					],
					"exclusions": [
						{
							"code": "trades",
							"names": [
								{
									"language": "am",
									"name": "የቧንቧ፣ የኤሌክትሪክና ሌሎች የሙያ ሥራዎች"
								},
								{
									"language": "en",
									"name": "Plumbing, electrical work and other trades"
								}
							]
						},
						{
							"code": "laundry-and-ironing",
							"names": [
								{
									"language": "am",
									"name": "ልብስ ማጠብና መተኮስ፣ እንደ ተጨማሪ ካልተመረጡ በስተቀር"
								},
								{
									"language": "en",
									"name": "Laundry and ironing, unless chosen as extras"
								}
							]
						}
					],
					"zoneIds": [
						"01a2a7ec-220b-7d81-a9ce-c1ff83b759d3",
						"01a2a7ec-220c-7a75-bcd7-7d9e226d490a",
						"01a2a7ec-220d-77d9-9393-e887e1a9e7ac"
					]
				}
				"""));
	}

	@Test
	void getsTheFormInEffectOfAService() {
		Response response = get("/api/v1/markets/ET/catalogue/services/house-cleaning/form");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body()).containsEntry("serviceCode", "house-cleaning")
			.containsEntry("version", 1)
			.containsEntry("schemaVersion", 1)
			.containsKeys("versionId", "effectiveFrom", "definition");
		assertThat(response.body().get("effectiveFrom")).as("an ISO 8601 UTC instant")
			.isInstanceOfSatisfying(String.class,
					effectiveFrom -> assertThat(Instant.parse(effectiveFrom)).hasToString(effectiveFrom));
		assertThat(response.body().get("definition")).isInstanceOfSatisfying(Map.class,
				definition -> assertThat(definition).containsKeys("questions", "ui"));
		assertThat(response.body().toString()).contains("ቤትዎ").doesNotContain("needsReview");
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

	private static Map<String, Object> json(String text) {
		return JsonMapper.shared().readValue(text, new TypeReference<Map<String, Object>>() {
		});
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
