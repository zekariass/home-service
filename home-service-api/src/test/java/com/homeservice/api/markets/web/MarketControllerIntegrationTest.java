package com.homeservice.api.markets.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The public market reference endpoints over HTTP, through the real security, filters and error
 * handling: status codes, exact JSON shape, problem details and the correlation header.
 */
@IntegrationTest
class MarketControllerIntegrationTest {

	@LocalServerPort
	int port;

	@Test
	void listsActiveMarketsWithCurrencyAndLanguages() {
		Response response = get("/api/v1/markets");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.contentType()).isEqualTo(MediaType.APPLICATION_JSON);
		assertThat(response.body()).isEqualTo(Map.of("items", List.of(ethiopia())));
	}

	@Test
	void getsOneActiveMarketByCode() {
		Response response = get("/api/v1/markets/ET");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body()).isEqualTo(ethiopia());
	}

	@Test
	void listsTheActiveCitiesOfAMarket() {
		Response response = get("/api/v1/markets/ET/cities");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body()).isEqualTo(Map.of("items", List.of(Map.of("id",
				"01a2a257-e902-720c-ae6b-21560f08ddbf", "name", "Addis Ababa", "timeZone", "Africa/Addis_Ababa"))));
	}

	@Test
	void anUnknownMarketIsA404ProblemWithTheCorrelationId() {
		Response response = exchange(HttpMethod.GET, "/api/v1/markets/ZZ", "market-404", null);

		assertThat(response.status()).isEqualTo(404);
		assertThat(response.contentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(response.correlationId()).isEqualTo("market-404");
		assertThat(response.body()).containsEntry("status", 404)
			.containsEntry("title", "Not Found")
			.containsEntry("detail", "No active market has this code.")
			.containsEntry("correlationId", "market-404");
	}

	@Test
	void anInactiveMarketAndItsCitiesAreNotPublic() {
		assertThat(get("/api/v1/markets/UG").status()).isEqualTo(404);
		assertThat(get("/api/v1/markets/UG/cities").status()).isEqualTo(404);
		assertThat(get("/api/v1/markets/et").status()).isEqualTo(404);
	}

	@Test
	void successfulResponsesCarryTheCorrelationId() {
		assertThat(exchange(HttpMethod.GET, "/api/v1/markets", "market-list-1", null).correlationId())
			.isEqualTo("market-list-1");
	}

	@Test
	void onlyReadingMarketsIsPublic() {
		assertThat(exchange(HttpMethod.POST, "/api/v1/markets", null, null).status()).isIn(401, 403);
		assertThat(exchange(HttpMethod.DELETE, "/api/v1/markets/ET", null, null).status()).isIn(401, 403);
		assertThat(get("/api/v1/marketsx").status()).isIn(401, 403);
	}

	@Test
	void anUnknownMarketHeaderIsA400Problem() {
		Response response = exchange(HttpMethod.GET, "/api/v1/markets", "bad-market-header", "ZZ");

		assertThat(response.status()).isEqualTo(400);
		assertThat(response.contentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(response.body()).containsEntry("detail", "The X-Market header does not name a known market.")
			.containsEntry("correlationId", "bad-market-header");
	}

	@Test
	void theMarketInThePathDecidesWhichCitiesAreListed() {
		Response response = exchange(HttpMethod.GET, "/api/v1/markets/ET/cities", null, "UG");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body()).extractingByKey("items").asList().hasSize(1);
	}

	private static Map<String, Object> ethiopia() {
		return Map.of("code", "ET", "name", "Ethiopia", "defaultCurrency",
				Map.of("code", "ETB", "exponent", 2, "name", "Ethiopian Birr"), "languages",
				List.of(Map.of("code", "am", "name", "Amharic", "script", "Ethi"),
						Map.of("code", "en", "name", "English", "script", "Latn")),
				"timeZone", "Africa/Addis_Ababa");
	}

	private Response get(String path) {
		return exchange(HttpMethod.GET, path, null, null);
	}

	private Response exchange(HttpMethod method, String path, @Nullable String correlationId,
			@Nullable String market) {
		return RestClient.create("http://localhost:" + port)
			.method(method)
			.uri(path)
			.headers(headers -> {
				if (correlationId != null) {
					headers.set("X-Correlation-Id", correlationId);
				}
				if (market != null) {
					headers.set("X-Market", market);
				}
			})
			.exchange((request, response) -> {
				String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
				HttpHeaders headers = response.getHeaders();
				return new Response(response.getStatusCode().value(), headers.getContentType(),
						headers.getFirst("X-Correlation-Id"),
						body.isEmpty() ? Map.of() : JsonMapper.shared().readValue(body, new TypeReference<>() { }));
			});
	}

	record Response(int status, @Nullable MediaType contentType, @Nullable String correlationId,
			Map<String, Object> body) {
	}

}
