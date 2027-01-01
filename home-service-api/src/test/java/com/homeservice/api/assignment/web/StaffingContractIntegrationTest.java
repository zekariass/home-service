package com.homeservice.api.assignment.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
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

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.assignment.AssignmentTestAccess;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The staffing and staff assignment operations (P1.C1b) answer as
 * {@code contracts/openapi/modules/assignment.yaml} says, over HTTP: statuses, the
 * {@code Cache-Control: no-store} header, bodies with no missing and no undocumented fields, the
 * sections withheld without their permissions, and the problems.
 */
@IntegrationTest
class StaffingContractIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final String STAFFING = "/api/v1/admin/occurrence-staffing/{occurrenceId}";

	static final String SLOTS = "/api/v1/admin/occurrence-staffing/{occurrenceId}/slots";

	static final String CREATE = "/api/v1/admin/occurrence-staffing/{occurrenceId}/assignments";

	static final String ASSIGNMENT = "/api/v1/admin/assignments/{assignmentId}";

	static final String[] ALL = { "assignment.manage-assignments", "assignment.view-assignments",
			"assignment.search-candidates", "assignment.override-recommendations", "assignment.view-provider-pay",
			"booking.view-requests" };

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityTestData identity;

	IdentityApi api;

	AssignmentTestAccess data;

	String staff;

	UUID occurrence;

	UUID provider;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new IdentityApi(this.port);
		this.data = new AssignmentTestAccess(this.context);
		this.data.ensurePayBook(NOW);
		this.staff = token(ALL);
		this.occurrence = this.data.occurrence(LocalDate.of(2033, 5, 3), LocalTime.of(10, 0), Duration.ofHours(2));
		this.provider = this.data.cleanerForOccurrences("Abebe", 0, NOW);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void theOperationsAnswerAsTheContractSays() {
		String staffing = "/api/v1/admin/occurrence-staffing/" + this.occurrence;
		Map<String, Object> record = call(HttpMethod.GET, staffing, STAFFING, null, this.staff, 200);
		assertThat(record).containsEntry("lockVersion", 0).containsKey("serviceLocation").doesNotContainKey("withheld");

		Map<String, Object> team = call(HttpMethod.PUT, staffing + "/slots", SLOTS,
				body("lockVersion", 0, "slots", List.of(body("slotId", this.occurrence, "role", "LEAD"),
						body("role", "HELPER"))),
				this.staff, 200);
		List<Map<String, Object>> slots = (List<Map<String, Object>>) team.get("slots");
		assertThat(slots).extracting(slot -> slot.get("status")).containsExactly("OPEN", "OPEN");
		String helperSlot = (String) slots.get(1).get("slotId");

		Map<String, Object> offered = create(body("lockVersion", 1, "slotId", this.occurrence, "providerId",
				this.provider, "mode", "OFFER", "alsoSms", true), this.staff, 201);
		assertThat(offered).containsEntry("status", "AWAITING_RESPONSE").containsKey("pay").containsKey("hold");
		String lead = (String) offered.get("id");
		call(HttpMethod.GET, "/api/v1/admin/assignments/" + lead, ASSIGNMENT, null, this.staff, 200);
		Map<String, Object> accepted = call(HttpMethod.POST, "/api/v1/admin/assignments/" + lead + "/response",
				ASSIGNMENT + "/response", body("lockVersion", 0, "response", "ACCEPTED", "channel", "PHONE",
						"respondedAt", NOW.toString()),
				this.staff, 200);
		assertThat(accepted).containsEntry("status", "ACCEPTED");
		Map<String, Object> released = call(HttpMethod.POST, "/api/v1/admin/assignments/" + lead + "/release",
				ASSIGNMENT + "/release", body("lockVersion", 1, "reasonCode", "OTHER", "note", "Example note"),
				this.staff, 200);
		assertThat(released).containsEntry("status", "RELEASED").containsEntry("note", "Example note");

		UUID helper = this.data.cleanerForOccurrences("Helper", 200, NOW);
		Map<String, Object> candidate = create(body("lockVersion", 4, "slotId", helperSlot, "providerId", helper,
				"mode", "IDENTIFY_CANDIDATE", "override", body("reasonCode", "TEAM_COMPOSITION")), this.staff, 201);
		String helperAssignment = (String) candidate.get("id");
		call(HttpMethod.POST, "/api/v1/admin/assignments/" + helperAssignment + "/offer", ASSIGNMENT + "/offer",
				body("lockVersion", 0), this.staff, 200);
		Map<String, Object> cancelled = call(HttpMethod.POST,
				"/api/v1/admin/assignments/" + helperAssignment + "/cancellation", ASSIGNMENT + "/cancellation",
				body("lockVersion", 1, "reasonCode", "PROVIDER_UNREACHABLE"), this.staff, 200);
		assertThat(cancelled).containsEntry("status", "CANCELLED");
		assertThat((List<Map<String, Object>>) cancelled.get("history")).extracting(entry -> entry.get("to"))
			.containsExactly("CANDIDATE_IDENTIFIED", "AWAITING_RESPONSE", "CANCELLED");

		Map<String, Object> after = call(HttpMethod.GET, staffing, STAFFING, null, this.staff, 200);
		assertThat((List<Map<String, Object>>) after.get("slots")).allSatisfy(slot -> {
			assertThat(slot.get("status")).isEqualTo("OPEN");
			assertThat((List<?>) slot.get("past")).hasSize(1);
		});
	}

	/** A late withdrawal through operations (Q13): the record escalated, and the occurrence back to SCHEDULED. */
	@Test
	@SuppressWarnings("unchecked")
	void aLateWithdrawalAnswersAsTheContractSays() {
		Map<String, Object> accepted = create(body("lockVersion", 0, "slotId", this.occurrence, "providerId",
				this.provider, "mode", "RECORD_ACCEPTANCE", "response",
				body("channel", "PHONE", "respondedAt", NOW.toString())), this.staff, 201);
		Instant late = Instant.parse("2033-05-03T05:00:00Z");
		this.clock.fixAt(late);
		this.staff = token(ALL);

		Map<String, Object> released = call(HttpMethod.POST,
				"/api/v1/admin/assignments/" + accepted.get("id") + "/release", ASSIGNMENT + "/release",
				body("lockVersion", accepted.get("lockVersion"), "reasonCode", "PROVIDER_CANNOT_ATTEND"), this.staff,
				200);

		assertThat((Map<String, Object>) released.get("ended")).containsEntry("staffReasonCode",
				"PROVIDER_CANNOT_ATTEND");
		Map<String, Object> record = call(HttpMethod.GET, "/api/v1/admin/occurrence-staffing/" + this.occurrence,
				STAFFING, null, this.staff, 200);
		assertThat(record).containsEntry("escalated", true).containsEntry("escalatedAt", late.toString())
			.containsEntry("occurrenceStatus", "SCHEDULED");
	}

	@Test
	void sectionsAreWithheldWithoutTheirPermissions() {
		Map<String, Object> offered = create(body("lockVersion", 0, "slotId", this.occurrence, "providerId",
				this.provider, "mode", "OFFER"), this.staff, 201);
		String reader = token("assignment.view-assignments");

		Map<String, Object> assignment = call(HttpMethod.GET, "/api/v1/admin/assignments/" + offered.get("id"),
				ASSIGNMENT, null, reader, 200);
		assertThat(assignment).doesNotContainKey("pay").containsEntry("withheld", List.of("PAY"));
		Map<String, Object> record = call(HttpMethod.GET, "/api/v1/admin/occurrence-staffing/" + this.occurrence,
				STAFFING, null, reader, 200);
		assertThat(record).doesNotContainKey("serviceLocation").containsEntry("withheld", List.of("SERVICE_LOCATION"));
	}

	@Test
	void problemsAnswerAsTheContractSays() {
		Map<String, Object> offer = body("lockVersion", 0, "slotId", this.occurrence, "providerId", this.provider,
				"mode", "OFFER");
		String path = "/api/v1/admin/occurrence-staffing/" + this.occurrence + "/assignments";

		IdentityApi.Answer withoutKey = this.api.exchange(HttpMethod.POST, path, offer, "ET", this.staff);
		assertThat(withoutKey.status()).isEqualTo(400);
		create(body("lockVersion", 0, "slotId", this.occurrence, "providerId", this.provider, "mode",
				"IDENTIFY_CANDIDATE", "alsoSms", true), this.staff, 400);
		create(body("lockVersion", 0, "slotId", this.occurrence, "providerId", this.provider, "mode",
				"RECORD_ACCEPTANCE"), this.staff, 400);
		String noOverride = token("assignment.manage-assignments", "assignment.view-assignments",
				"assignment.search-candidates");
		create(body("lockVersion", 0, "slotId", this.occurrence, "providerId", this.provider, "mode", "OFFER",
				"override", body("reasonCode", "TEAM_COMPOSITION")), noOverride, 403);
		create(body("lockVersion", 5, "slotId", this.occurrence, "providerId", this.provider, "mode", "OFFER"),
				this.staff, 409);
		Map<String, Object> unknownSlot = create(body("lockVersion", 0, "slotId", UuidV7.next(), "providerId",
				this.provider, "mode", "OFFER"), this.staff, 422);
		assertThat(unknownSlot.get("errors")).isEqualTo(List.of(body("pointer", "/slotId", "code", "unknown_slot")));
		call(HttpMethod.GET, "/api/v1/admin/assignments/" + UuidV7.next(), ASSIGNMENT, null, this.staff, 404);
		call(HttpMethod.GET, "/api/v1/admin/occurrence-staffing/" + UuidV7.next(), STAFFING, null, this.staff, 404);

		Map<String, Object> offered = create(offer, this.staff, 201);
		Map<String, Object> taken = call(HttpMethod.POST, "/api/v1/admin/assignments/" + offered.get("id") + "/release",
				ASSIGNMENT + "/release", body("lockVersion", 0, "reasonCode", "STAFFING_CHANGED"), this.staff, 409);
		assertThat(taken).containsEntry("type", "urn:home-service:problem:assignment-state-conflict");
		call(HttpMethod.POST, "/api/v1/admin/assignments/" + offered.get("id") + "/cancellation",
				ASSIGNMENT + "/cancellation", body("lockVersion", 0, "reasonCode", "OTHER"), this.staff, 400);

		// Fields a body's schema does not have (additionalProperties: false) are refused.
		String assignment = "/api/v1/admin/assignments/" + offered.get("id");
		String staffing = "/api/v1/admin/occurrence-staffing/" + this.occurrence;
		call(HttpMethod.POST, assignment + "/offer", ASSIGNMENT + "/offer", body("lockVersion", 0, "extra", true),
				this.staff, 400);
		call(HttpMethod.POST, assignment + "/response", ASSIGNMENT + "/response", body("lockVersion", 0, "response",
				"ACCEPTED", "channel", "PHONE", "respondedAt", NOW.toString(), "extra", 1), this.staff, 400);
		call(HttpMethod.POST, assignment + "/release", ASSIGNMENT + "/release",
				body("lockVersion", 0, "reasonCode", "STAFFING_CHANGED", "extra", 1), this.staff, 400);
		call(HttpMethod.POST, assignment + "/cancellation", ASSIGNMENT + "/cancellation",
				body("lockVersion", 0, "reasonCode", "PROVIDER_UNREACHABLE", "extra", 1), this.staff, 400);
		call(HttpMethod.PUT, staffing + "/slots", SLOTS,
				body("lockVersion", 1, "slots", List.of(body("slotId", this.occurrence, "role", "LEAD")), "extra", 1),
				this.staff, 400);
		call(HttpMethod.PUT, staffing + "/slots", SLOTS,
				body("lockVersion", 1, "slots", List.of(body("slotId", this.occurrence, "role", "LEAD", "extra", 1))),
				this.staff, 400);
		create(body("lockVersion", 1, "slotId", this.occurrence, "providerId", this.provider, "mode", "OFFER",
				"override", body("reasonCode", "TEAM_COMPOSITION", "extra", 1)), this.staff, 400);

		// An answer from before the offer was sent.
		Map<String, Object> early = call(HttpMethod.POST, assignment + "/response", ASSIGNMENT + "/response",
				body("lockVersion", 0, "response", "ACCEPTED", "channel", "PHONE", "respondedAt",
						NOW.minusSeconds(1).toString()),
				this.staff, 422);
		assertThat(early.get("errors")).isEqualTo(List.of(body("pointer", "/respondedAt", "code", "before_offer")));

		// A final refusal is answered again for its Idempotency-Key.
		UUID other = this.data.cleanerForOccurrences("Other", 200, NOW);
		Map<String, String> key = Map.of("Idempotency-Key", "test-key-" + UuidV7.next());
		Map<String, Object> second = body("lockVersion", 1, "slotId", this.occurrence, "providerId", other, "mode",
				"IDENTIFY_CANDIDATE", "override", body("reasonCode", "TEAM_COMPOSITION"));
		Map<String, Object> refused = call(HttpMethod.POST, path, CREATE, second, this.staff, 409, key);
		Map<String, Object> replayed = call(HttpMethod.POST, path, CREATE, second, this.staff, 409, key);
		assertThat(replayed).containsEntry("type", refused.get("type"))
			.containsEntry("title", refused.get("title"))
			.containsKey("correlationId");
		assertThat((String) replayed.get("detail")).contains("answer again");
	}

	private Map<String, Object> create(Map<String, Object> body, String token, int status) {
		return call(HttpMethod.POST, "/api/v1/admin/occurrence-staffing/" + this.occurrence + "/assignments", CREATE,
				body, token, status, Map.of("Idempotency-Key", "test-key-" + UuidV7.next()));
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			String token, int status) {
		return call(method, path, contractPath, body, token, status, Map.of());
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			String token, int status, Map<String, String> headers) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, "ET", token, headers);
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header))
			.as(header)
			.isNotNull());
		if (status == 200 || status == 201) {
			assertThat(answer.headers().getFirst("Cache-Control")).isEqualTo("no-store");
		}
		Object parsed = JsonMapper.shared().readValue(answer.body(), Object.class);
		assertThat(this.contract.violations(parsed, documented.schema(answer.contentType())))
			.as(method + " " + path + ": " + answer.body())
			.isEmpty();
		return answer.json();
	}

	private String token(String... permissions) {
		return this.identity.staffToken(
				this.identity.staffUser("test-staffing-" + UuidV7.next(), List.of("ET"), permissions), NOW);
	}

	private static Map<String, Object> body(Object... pairs) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			body.put((String) pairs[i], pairs[i + 1]);
		}
		return body;
	}

}
