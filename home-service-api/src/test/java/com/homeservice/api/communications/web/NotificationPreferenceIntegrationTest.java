package com.homeservice.api.communications.web;

import static com.homeservice.api.communications.TestEntities.ETHIOPIA;
import static com.homeservice.api.communications.TestEntities.UGANDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.communications.ChannelOptOutNotAllowedException;
import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.communications.NotificationPreferenceService;
import com.homeservice.api.communications.web.NotificationPreferencesUpdateRequest.ChannelChoice;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

import tools.jackson.databind.json.JsonMapper;

/**
 * Customer channel preferences: stored per customer and market, the in-app inbox always on, the
 * contract's shapes, and the endpoints denied until identity and access (P0.12) exists.
 */
@IntegrationTest
class NotificationPreferenceIntegrationTest {

	@LocalServerPort
	int port;

	@Autowired
	NotificationPreferenceService preferences;

	@Autowired
	NotificationPreferenceController controller;

	@Autowired
	JdbcClient jdbc;

	private final UUID customerId = UuidV7.next();

	private final TestingAuthenticationToken signedIn = new TestingAuthenticationToken(customerId.toString(), null);

	private final OpenApiContract contract = OpenApiContract.load();

	@AfterEach
	void deleteThisTestsRows() {
		jdbc.sql("DELETE FROM customer_notification_preferences WHERE customer_id = :customer")
			.param("customer", customerId)
			.update();
	}

	@Test
	void aCustomerWhoHasNotChosenGetsTheDefaults() {
		NotificationPreferencesResponse response = MarketScope.call(ETHIOPIA, () -> controller.get(signedIn));

		assertThat(response.channels()).extracting(NotificationPreferencesResponse.ChannelPreferenceResponse::enabled)
			.containsOnly(true);
		assertThat(response.channels()).extracting(NotificationPreferencesResponse.ChannelPreferenceResponse::channel)
			.containsExactly("SMS", "PUSH", "EMAIL", "IN_APP");
	}

	@Test
	void choicesAreKeptPerCustomerAndMarket() {
		NotificationPreferencesResponse updated = MarketScope.call(ETHIOPIA, () -> controller.update(signedIn,
				new NotificationPreferencesUpdateRequest(List.of(new ChannelChoice(NotificationChannel.SMS, false)))));
		MarketScope.run(ETHIOPIA, () -> preferences.update(customerId, Map.of(NotificationChannel.EMAIL, false)));
		MarketScope.run(ETHIOPIA, () -> preferences.update(customerId, Map.of(NotificationChannel.EMAIL, true)));

		assertThat(updated.channels().getFirst().enabled()).isFalse();
		assertThat(MarketScope.call(ETHIOPIA, () -> preferences.get(customerId)).channels())
			.extracting(channel -> channel.channel() + "=" + channel.enabled())
			.containsExactly("SMS=false", "PUSH=true", "EMAIL=true", "IN_APP=true");
		assertThat(MarketScope.call(UGANDA, () -> preferences.get(customerId)).channels())
			.as("another market has its own choices")
			.allSatisfy(channel -> assertThat(channel.enabled()).isTrue());
		assertThat(jdbc.sql("SELECT count(*) FROM customer_notification_preferences WHERE customer_id = :customer")
			.param("customer", customerId)
			.query(Integer.class)
			.single()).isEqualTo(2);
	}

	@Test
	void theInAppInboxCannotBeTurnedOff() {
		assertThatExceptionOfType(ChannelOptOutNotAllowedException.class)
			.isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> controller.update(signedIn,
					new NotificationPreferencesUpdateRequest(List.of(new ChannelChoice(NotificationChannel.IN_APP, false))))));
	}

	@Test
	void aChannelListedTwiceIsRejected() {
		NotificationPreferencesUpdateRequest twice = new NotificationPreferencesUpdateRequest(
				List.of(new ChannelChoice(NotificationChannel.SMS, false), new ChannelChoice(NotificationChannel.SMS, true)));

		assertThatExceptionOfType(DuplicateChannelException.class)
			.isThrownBy(() -> MarketScope.run(ETHIOPIA, () -> controller.update(signedIn, twice)));
	}

	@Test
	void aRequestWithoutAMarketIsRejected() {
		assertThatExceptionOfType(MarketRequiredException.class).isThrownBy(() -> controller.get(signedIn));
	}

	@Test
	void responsesMatchTheContractAndItsExamples() {
		NotificationPreferencesResponse response = MarketScope.call(ETHIOPIA, () -> controller.get(signedIn));
		Object body = JsonMapper.shared().readValue(JsonMapper.shared().writeValueAsString(response), Object.class);

		for (String method : List.of("GET", "PUT")) {
			OpenApiContract.Response documented = contract.response(method, "/api/v1/me/notification-preferences", 200);
			assertThat(contract.violations(body, documented.schema("application/json"))).isEmpty();
			assertThat(contract.violations(documented.example("application/json"), documented.schema("application/json")))
				.isEmpty();
		}
	}

	@ParameterizedTest(name = "{0} is denied")
	@CsvSource({ "GET", "PUT" })
	void theEndpointsAreDeniedUntilCustomersCanSignIn(String method) {
		RestClient.RequestBodySpec request = RestClient.create("http://localhost:" + port)
			.method(HttpMethod.valueOf(method))
			.uri("/api/v1/me/notification-preferences")
			.header("X-Market", "ET");
		if (method.equals("PUT")) {
			request.contentType(MediaType.APPLICATION_JSON).body("{\"channels\":[{\"channel\":\"SMS\",\"enabled\":false}]}");
		}
		int status = request.exchange((sent, response) -> response.getStatusCode().value());

		assertThat(status).isIn(401, 403);
		assertThat(jdbc.sql("SELECT count(*) FROM customer_notification_preferences WHERE customer_id = :customer")
			.param("customer", customerId)
			.query(Integer.class)
			.single()).isZero();
	}

}
