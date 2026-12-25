package com.homeservice.api.assignment.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.assignment.AssignmentTestAccess;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The assignment endpoints implemented so far answer as
 * {@code contracts/openapi/modules/assignment.yaml} says, over HTTP: the candidate search and the
 * provider work schedule, with their documented statuses, headers ({@code Cache-Control: no-store})
 * and bodies (no missing and no undocumented fields), problems included.
 */
@IntegrationTest
class AssignmentContractIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final String SEARCH = "/api/v1/admin/candidate-searches";

	static final String SCHEDULE = "/api/v1/admin/provider-schedules/{providerId}";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityTestData identity;

	IdentityApi api;

	AssignmentTestAccess data;

	UUID staffUser;

	String staff;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new IdentityApi(this.port);
		this.data = new AssignmentTestAccess(this.context);
		this.staffUser = this.identity.staffUser("test-assignment-staff-" + UuidV7.next(), List.of("ET"),
				"assignment.search-candidates", "assignment.view-assignments", "booking.view-requests");
		this.staff = this.identity.staffToken(this.staffUser, NOW);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void theSearchAndTheScheduleAnswerAsTheContractSays() {
		UUID near = this.data.providerAtBole("Near", 0, NOW);
		UUID ineligible = this.data.ineligibleProviderAtBole("Ineligible", 500, NOW);
		UUID busy = this.data.providerAtBole("Busy", -500, NOW);
		this.data.hold(busy, AssignmentTestAccess.STARTS.plus(Duration.ofHours(1)),
				AssignmentTestAccess.ENDS.plus(Duration.ofHours(1)), NOW.plus(Duration.ofDays(1)));
		UUID requestId = this.data.requestTarget();

		Map<String, Object> result = call(HttpMethod.POST, SEARCH, SEARCH, requestSearch(requestId), "ET", this.staff,
				200);

		List<Map<String, Object>> candidates = (List<Map<String, Object>>) result.get("candidates");
		List<Map<String, Object>> notAssignable = (List<Map<String, Object>>) result.get("notAssignable");
		assertThat(candidates).extracting(candidate -> candidate.get("providerId")).contains(near.toString());
		assertThat(notAssignable).extracting(provider -> provider.get("providerId"))
			.contains(ineligible.toString(), busy.toString());
		assertThat(result.get("withheld")).isEqualTo(List.of("VETTING_DETAILS"));

		Map<String, Object> schedule = call(HttpMethod.GET,
				"/api/v1/admin/provider-schedules/" + busy + "?from=2033-05-02&to=2033-05-04", SCHEDULE, null, "ET",
				this.staff, 200);
		List<Map<String, Object>> days = (List<Map<String, Object>>) schedule.get("days");
		assertThat(days).extracting(day -> day.get("date")).containsExactly("2033-05-02", "2033-05-03", "2033-05-04");
		assertThat(days.get(1).get("assignedMinutes")).isEqualTo(120);
		assertThat((List<Map<String, Object>>) days.get(1).get("blocks")).singleElement()
			.satisfies(block -> assertThat(block).containsEntry("kind", "HOLD").containsKey("holdId"));
		call(HttpMethod.GET, "/api/v1/admin/provider-schedules/" + near, SCHEDULE, null, "ET", this.staff, 200);
	}

	@Test
	void problemsAnswerAsTheContractSays() {
		UUID requestId = this.data.requestTarget();
		UUID provider = this.data.providerAtBole("Near", 0, NOW);

		call(HttpMethod.POST, SEARCH, SEARCH, requestSearch(requestId), null, this.staff, 400);
		call(HttpMethod.POST, SEARCH, SEARCH, body("target", body("type", "REQUEST")), "ET", this.staff, 400);
		String searchOnly = this.identity.staffToken(this.identity.staffUser("test-assignment-search-" + UuidV7.next(),
				List.of("ET"), "assignment.search-candidates"), NOW);
		call(HttpMethod.POST, SEARCH, SEARCH, requestSearch(requestId), "ET", searchOnly, 403);
		String nobody = this.identity.staffToken(
				this.identity.staffUser("test-assignment-nobody-" + UuidV7.next(), List.of("ET"), "support.read-complaints"),
				NOW);
		call(HttpMethod.POST, SEARCH, SEARCH, requestSearch(requestId), "ET", nobody, 403);
		call(HttpMethod.POST, SEARCH, SEARCH, body("target", body("type", "OCCURRENCE", "occurrenceId", UuidV7.next())),
				"ET", this.staff, 404);
		Map<String, Object> unknown = call(HttpMethod.POST, SEARCH, SEARCH, requestSearch(UuidV7.next()), "ET",
				this.staff, 422);
		assertThat(unknown.get("errors")).isEqualTo(List.of(body("pointer", "/target/requestId", "code",
				"request_target_unknown")));

		call(HttpMethod.GET, "/api/v1/admin/provider-schedules/" + UuidV7.next(), SCHEDULE, null, "ET", this.staff, 404);
		call(HttpMethod.GET, "/api/v1/admin/provider-schedules/" + provider, SCHEDULE, null, null, this.staff, 400);
		call(HttpMethod.GET, "/api/v1/admin/provider-schedules/" + provider + "?from=2033-05-02&to=2033-06-05",
				SCHEDULE, null, "ET", this.staff, 400);
		call(HttpMethod.GET, "/api/v1/admin/provider-schedules/" + provider, SCHEDULE, null, "ET", searchOnly, 403);

		Timestamp recent = Timestamp.from(NOW.minusSeconds(60));
		for (int i = 0; i < 60; i++) {
			this.jdbc.sql("""
					insert into candidate_searches (id, market_id, staff_user_id, searched_at)
					values (:id, :market, :staff, :at)""")
				.param("id", UuidV7.next())
				.param("market", AssignmentTestAccess.ETHIOPIA)
				.param("staff", this.staffUser)
				.param("at", recent)
				.update();
		}
		IdentityApi.Answer limited = this.api.exchange(HttpMethod.POST, SEARCH, requestSearch(requestId), "ET",
				this.staff);
		assertThat(limited.headers().getFirst("Retry-After")).isEqualTo("3540");
		call(HttpMethod.POST, SEARCH, SEARCH, requestSearch(requestId), "ET", this.staff, 429);
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			@Nullable String market, String token, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, market, token);
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header))
			.as(header)
			.isNotNull());
		if (status == 200) {
			assertThat(answer.headers().getFirst("Cache-Control")).isEqualTo("no-store");
		}
		Object parsed = JsonMapper.shared().readValue(answer.body(), Object.class);
		assertThat(this.contract.violations(parsed, documented.schema(answer.contentType())))
			.as(method + " " + path + ": " + answer.body())
			.isEmpty();
		return answer.json();
	}

	private static Map<String, Object> requestSearch(UUID requestId) {
		return body("target", body("type", "REQUEST", "requestId", requestId, "startsAt",
				AssignmentTestAccess.STARTS.toString(), "endsAt", AssignmentTestAccess.ENDS.toString()), "languageCodes",
				List.of("am"));
	}

	private static Map<String, Object> body(Object... pairs) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			body.put((String) pairs[i], pairs[i + 1]);
		}
		return body;
	}

}
