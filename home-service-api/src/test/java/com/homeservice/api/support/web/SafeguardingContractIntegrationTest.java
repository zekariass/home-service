package com.homeservice.api.support.web;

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
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.support.FirstVisitReviewView;
import com.homeservice.api.support.MeetAndGreetView;
import com.homeservice.api.support.SafeguardingTestData;

import tools.jackson.databind.json.JsonMapper;

/**
 * The safeguarding operations of P1.S1-1 and P1.S1-2 answer as {@code contracts/openapi/modules/support.yaml}
 * says, over HTTP: bodies with no missing and no undocumented fields, {@code Cache-Control:
 * no-store}, the sections withheld without their permissions, the officer's permission (Q1; no
 * migration grants it, {@code SafeguardingOfficerSeedTests}), Q6(a) and the access log (Q11, Q12).
 * Fake data only.
 */
@IntegrationTest
class SafeguardingContractIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final String BASE = "/api/v1/admin/safeguarding";

	static final String MEET_AND_GREET = BASE + "/meet-and-greets/{meetAndGreetId}";

	static final String APPROVE = "support.approve-safeguarding";

	static final String VIEW = "support.view-safeguarding";

	static final String NOTES = "support.view-safeguarding-notes";

	static final String MANAGE = "support.manage-meet-and-greets";

	static final String ACCESS_LOG = "support.view-access-log";

	static final String VETTING = "provider.view-vetting-details";

	static final String RECORD = "support.record-first-visit-reviews";

	static final String REVIEW = BASE + "/first-visit-reviews/{reviewId}";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	AgreementService agreements;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityTestData identity;

	IdentityApi api;

	AssignmentTestAccess assignment;

	SafeguardingTestData safeguarding;

	String care;

	UUID household;

	UUID agreement;

	UUID provider;

	UUID managerId;

	UUID officerId;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new IdentityApi(this.port);
		this.assignment = new AssignmentTestAccess(this.context);
		this.safeguarding = new SafeguardingTestData(this.context);
		this.care = this.assignment.enhancedService(NOW);
		this.household = UuidV7.next();
		UUID occurrence = this.assignment.occurrence(this.care, this.household, LocalDate.of(2033, 5, 3),
				LocalTime.of(10, 0), Duration.ofHours(2), "Example");
		this.agreement = MarketScope.call(SafeguardingTestData.ETHIOPIA, () -> this.agreements.occurrence(occurrence))
			.agreementId();
		this.provider = this.assignment.providerAtBole("Near", 0, NOW);
		this.assignment.passEnhancedChecks(List.of(this.provider), NOW);
		this.safeguarding.completeTraining(this.provider, NOW);
		this.managerId = user(MANAGE, VIEW, NOTES, VETTING);
		this.officerId = user(APPROVE, VIEW);
	}

	@AfterEach
	void tearDown() {
		this.safeguarding.deleteAll();
		this.assignment.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void theRequirementsAndAClearanceAnswerAsTheContractSays() {
		Map<String, Object> requirements = call(HttpMethod.GET, BASE + "/requirements", BASE + "/requirements", null,
				token(this.managerId), 200);
		assertThat(requirements).containsEntry("inPersonFirstPlacementCategoryCodes", List.of("childcare"));

		String clearance = BASE + "/providers/" + this.provider + "/clearance?serviceCode=" + this.care
				+ "&customerId=" + this.household;
		Map<String, Object> full = call(HttpMethod.GET, clearance, BASE + "/providers/{providerId}/clearance", null,
				token(this.managerId), 200);
		assertThat(full).containsEntry("met", false).doesNotContainKey("withheld");
		assertThat((List<Map<String, Object>>) full.get("items")).extracting(item -> item.get("code"))
			.containsExactly("police-clearance", "health-check", "safeguarding-training", "meet-and-greet");

		Map<String, Object> withheld = call(HttpMethod.GET, clearance, BASE + "/providers/{providerId}/clearance",
				null, token(user(VIEW)), 200);
		assertThat(withheld).containsEntry("withheld", List.of("VETTING_DETAILS"));
		assertThat((List<Map<String, Object>>) withheld.get("items")).extracting(item -> item.get("kind"))
			.doesNotContain("PROVIDER_CHECK");

		call(HttpMethod.GET, BASE + "/providers/" + UuidV7.next() + "/clearance?serviceCode=" + this.care,
				BASE + "/providers/{providerId}/clearance", null, token(this.managerId), 404);
		Map<String, Object> unknown = call(HttpMethod.GET,
				BASE + "/providers/" + this.provider + "/clearance?serviceCode=no-such-service",
				BASE + "/providers/{providerId}/clearance", null, token(this.managerId), 422);
		assertThat(unknown.get("errors")).isEqualTo(List.of(body("pointer", "/serviceCode", "code", "service_unknown")));
	}

	@Test
	void aMeetAndGreetAnswersAsTheContractSaysAndTheRecorderNeverDecidesIt() {
		UUID recorder = user(MANAGE, VIEW, APPROVE);
		Instant start = NOW.plus(Duration.ofHours(1));
		Map<String, Object> scheduled = call(HttpMethod.POST, BASE + "/meet-and-greets", BASE + "/meet-and-greets",
				body("providerId", this.provider, "context", body("agreementId", this.agreement), "mode", "VIDEO",
						"scheduledStart", start.toString(), "scheduledEnd", start.plusSeconds(1800).toString(), "note",
						"Example scheduling note"),
				token(recorder), 201, Map.of("Idempotency-Key", "test-key-" + UuidV7.next()));
		String id = (String) scheduled.get("id");
		this.safeguarding.track(UUID.fromString(id));
		assertThat(scheduled).containsEntry("status", "SCHEDULED")
			.containsEntry("customerId", this.household.toString())
			.doesNotContainKey("notes");
		String path = BASE + "/meet-and-greets/" + id;

		this.clock.fixAt(NOW.plus(Duration.ofHours(2)));
		Map<String, Object> held = call(HttpMethod.POST, path + "/outcome", MEET_AND_GREET + "/outcome",
				body("lockVersion", scheduled.get("lockVersion"), "result", "SUITABLE", "heldAt", start.toString(),
						"mode", "VIDEO", "conductedBy", recorder),
				token(recorder), 200);
		assertThat(held).containsEntry("status", "AWAITING_APPROVAL");

		// The recorder cannot decide it, though holding the officer's permission (Q6(a)); staff without
		// the permission cannot either: the same generic 403.
		call(HttpMethod.POST, path + "/decision", MEET_AND_GREET + "/decision",
				body("lockVersion", held.get("lockVersion"), "decision", "APPROVE"), token(recorder), 403);
		call(HttpMethod.POST, path + "/decision", MEET_AND_GREET + "/decision",
				body("lockVersion", held.get("lockVersion"), "decision", "APPROVE"), token(this.managerId), 403);
		Map<String, Object> rejected = call(HttpMethod.POST, path + "/decision", MEET_AND_GREET + "/decision",
				body("lockVersion", held.get("lockVersion"), "decision", "REJECT"), token(this.officerId), 200);
		assertThat(rejected).containsEntry("status", "REJECTED");

		Map<String, Object> notCleared = call(HttpMethod.POST, BASE + "/meet-and-greets", BASE + "/meet-and-greets",
				body("providerId", this.assignment.providerAtBole("Other", 50, NOW), "context",
						body("agreementId", this.agreement), "mode", "IN_PERSON", "scheduledStart",
						NOW.plus(Duration.ofHours(3)).toString(), "scheduledEnd", NOW.plus(Duration.ofHours(4)).toString()),
				token(this.managerId), 422, Map.of("Idempotency-Key", "test-key-" + UuidV7.next()));
		assertThat(notCleared.get("errors"))
			.isEqualTo(List.of(body("pointer", "/providerId", "code", "provider_not_cleared")));
	}

	@Test
	@SuppressWarnings("unchecked")
	void theOfficerApprovesAndNotesAreShownOnlyWithTheirPermissionAndLogged() {
		MeetAndGreetView approvedView = this.safeguarding.awaitingApproval(this.provider, this.agreement,
				Actor.staff(this.managerId.toString()));
		String path = BASE + "/meet-and-greets/" + approvedView.id();

		call(HttpMethod.POST, path + "/decision", MEET_AND_GREET + "/decision",
				body("lockVersion", approvedView.lockVersion(), "decision", "APPROVE"), token(this.managerId), 403);
		Map<String, Object> approved = call(HttpMethod.POST, path + "/decision", MEET_AND_GREET + "/decision",
				body("lockVersion", approvedView.lockVersion(), "decision", "APPROVE", "note", "Example decision note"),
				token(this.officerId), 200);
		assertThat(approved).containsEntry("status", "APPROVED");
		assertThat((Map<String, Object>) approved.get("decision")).containsEntry("decision", "APPROVE");

		Map<String, Object> withheld = call(HttpMethod.GET, path, MEET_AND_GREET, null, token(this.officerId), 200);
		assertThat(withheld).doesNotContainKey("notes").containsEntry("withheld", List.of("SAFEGUARDING_NOTES"));
		assertThat(this.safeguarding.accesses(approvedView.id())).isZero();

		Map<String, Object> withNotes = call(HttpMethod.GET, path, MEET_AND_GREET, null, token(this.managerId), 200);
		assertThat((List<Map<String, Object>>) withNotes.get("notes")).extracting(note -> note.get("text"))
			.containsExactly("Example decision note");
		assertThat(this.safeguarding.accesses(approvedView.id())).isEqualTo(1);

		// The access log: only with its permission (Q12), and the read is itself audited. Its range ends
		// before now (exclusive), so the clock moves on a second first.
		this.clock.fixAt(this.clock.instant().plusSeconds(1));
		String log = BASE + "/access-log?recordType=support.meet-and-greet&recordId=" + approvedView.id();
		call(HttpMethod.GET, log, BASE + "/access-log", null, token(this.managerId), 403);
		Map<String, Object> page = call(HttpMethod.GET, log, BASE + "/access-log", null, token(user(ACCESS_LOG)),
				200);
		assertThat((List<Map<String, Object>>) page.get("items")).singleElement().satisfies(entry -> {
			assertThat(entry).containsEntry("customerId", this.household.toString())
				.containsEntry("sections", List.of("staff-notes"))
				.containsEntry("purpose", "safeguarding-review")
				.containsEntry("classification", "CHILD_OR_ELDERLY");
			assertThat((Map<String, Object>) entry.get("accessor")).containsEntry("id", this.managerId.toString());
		});
		Map<String, Object> tooLong = call(HttpMethod.GET,
				BASE + "/access-log?from=2031-01-01T00:00:00Z&to=2033-01-01T00:00:00Z", BASE + "/access-log", null,
				token(user(ACCESS_LOG)), 422);
		assertThat(tooLong.get("errors")).isEqualTo(List.of(body("pointer", "/from", "code", "range_too_long")));

		Map<String, Object> revoked = call(HttpMethod.POST, path + "/revocation", MEET_AND_GREET + "/revocation",
				body("lockVersion", approved.get("lockVersion"), "reasonCode", "SAFEGUARDING_CONCERN"),
				token(this.officerId), 200);
		assertThat(revoked).containsEntry("status", "REVOKED");
		assertThat((List<Map<String, Object>>) revoked.get("history")).extracting(change -> change.get("to"))
			.containsExactly("SCHEDULED", "AWAITING_APPROVAL", "APPROVED", "REVOKED");
	}

	@Test
	@SuppressWarnings("unchecked")
	void aFirstVisitReviewAndTheQueueAnswerAsTheContractSaysAndOnlyTheOfficerDecides() {
		FirstVisitReviewView pending = this.safeguarding.pendingReview(this.provider, this.household, this.care,
				NOW.minus(Duration.ofHours(3)));
		String path = BASE + "/first-visit-reviews/" + pending.id();
		UUID supervisor = user(RECORD, VIEW, APPROVE);

		Map<String, Object> queue = call(HttpMethod.GET, BASE + "/queue?kind=FIRST_VISIT_REVIEW_DUE", BASE + "/queue",
				null, token(this.officerId), 200);
		assertThat((List<Map<String, Object>>) queue.get("items"))
			.filteredOn(item -> item.get("recordId").equals(pending.id().toString()))
			.singleElement()
			.satisfies(item -> assertThat(item).containsEntry("kind", "FIRST_VISIT_REVIEW_DUE")
				.containsEntry("overdue", false));
		call(HttpMethod.GET, BASE + "/queue?kind=FIRST_VISIT_REVIEW_DUE&kind=FIRST_VISIT_REVIEW_DUE", BASE + "/queue",
				null, token(this.officerId), 400);
		Map<String, Object> list = call(HttpMethod.GET, BASE + "/first-visit-reviews?providerId=" + this.provider,
				BASE + "/first-visit-reviews", null, token(this.officerId), 200);
		assertThat((List<Map<String, Object>>) list.get("items")).extracting(item -> item.get("id"))
			.containsExactly(pending.id().toString());

		call(HttpMethod.POST, path + "/finding", REVIEW + "/finding",
				body("lockVersion", pending.lockVersion(), "method", "CHECK_IN_CALL", "result", "CONCERNS",
						"performedAt", NOW.minus(Duration.ofHours(1)).toString(), "performedBy", supervisor),
				token(this.officerId), 403);
		Map<String, Object> found = call(HttpMethod.POST, path + "/finding", REVIEW + "/finding",
				body("lockVersion", pending.lockVersion(), "method", "CHECK_IN_CALL", "result", "CONCERNS",
						"performedAt", NOW.minus(Duration.ofHours(1)).toString(), "performedBy", supervisor, "note",
						"Example finding note"),
				token(supervisor), 200);
		assertThat(found).containsEntry("status", "AWAITING_APPROVAL");
		assertThat((Map<String, Object>) found.get("finding")).containsEntry("result", "CONCERNS");

		// The queue puts concerns first, ahead of an overdue review, and shows each review's result.
		FirstVisitReviewView overdue = this.safeguarding.pendingReview(this.provider, this.household, this.care,
				NOW.minus(Duration.ofHours(40)));
		List<Map<String, Object>> ordered = ((List<Map<String, Object>>) call(HttpMethod.GET, BASE + "/queue",
				BASE + "/queue", null, token(this.officerId), 200)
			.get("items")).stream()
			.filter(item -> List.of(pending.id().toString(), overdue.id().toString()).contains(item.get("recordId")))
			.toList();
		assertThat(ordered).extracting(item -> item.get("recordId"))
			.containsExactly(pending.id().toString(), overdue.id().toString());
		assertThat(ordered.get(0)).containsEntry("result", "CONCERNS");
		assertThat(ordered.get(1)).containsEntry("overdue", true);
		assertThat(ordered.get(1).get("result")).isNull();

		// Only the officer decides: staff without the officer's permission, and the supervisor who made
		// and recorded the call although holding it, get the same generic 403 (Q8).
		Object lockVersion = found.get("lockVersion");
		call(HttpMethod.POST, path + "/decision", REVIEW + "/decision",
				body("lockVersion", lockVersion, "decision", "APPROVE"), token(user(RECORD, VIEW, NOTES, MANAGE)), 403);
		call(HttpMethod.POST, path + "/decision", REVIEW + "/decision",
				body("lockVersion", lockVersion, "decision", "APPROVE"), token(supervisor), 403);
		Map<String, Object> approved = call(HttpMethod.POST, path + "/decision", REVIEW + "/decision",
				body("lockVersion", lockVersion, "decision", "APPROVE"), token(this.officerId), 200);
		assertThat(approved).containsEntry("status", "APPROVED");
		assertThat((Map<String, Object>) approved.get("decision")).containsEntry("decision", "APPROVE");

		Map<String, Object> withheld = call(HttpMethod.GET, path, REVIEW, null, token(this.officerId), 200);
		assertThat(withheld).doesNotContainKey("notes").containsEntry("withheld", List.of("SAFEGUARDING_NOTES"));
		assertThat(this.safeguarding.accesses(pending.id())).isZero();
		Map<String, Object> withNotes = call(HttpMethod.GET, path, REVIEW, null, token(this.managerId), 200);
		assertThat((List<Map<String, Object>>) withNotes.get("notes")).extracting(note -> note.get("text"))
			.containsExactly("Example finding note");
		assertThat(this.safeguarding.accesses(pending.id())).isEqualTo(1);
		assertThat((List<Map<String, Object>>) withNotes.get("history")).extracting(change -> change.get("to"))
			.containsExactly("PENDING", "AWAITING_APPROVAL", "APPROVED");
		call(HttpMethod.GET, BASE + "/first-visit-reviews/" + UuidV7.next(), REVIEW, null, token(this.officerId), 404);
	}

	@Test
	void problemsAnswerAsTheContractSays() {
		IdentityApi.Answer noMarket = this.api.exchange(HttpMethod.GET, BASE + "/requirements", null, null,
				token(this.managerId));
		assertThat(noMarket.status()).isEqualTo(400);
		call(HttpMethod.GET, BASE + "/requirements", BASE + "/requirements", null, token(user("booking.view-requests")),
				403);
		call(HttpMethod.GET, BASE + "/meet-and-greets/" + UuidV7.next(), MEET_AND_GREET, null, token(this.managerId),
				404);
		Map<String, Object> list = call(HttpMethod.GET, BASE + "/meet-and-greets?providerId=" + this.provider,
				BASE + "/meet-and-greets", null, token(this.managerId), 200);
		assertThat(list).containsEntry("items", List.of());
		IdentityApi.Answer withoutKey = this.api.exchange(HttpMethod.POST, BASE + "/meet-and-greets",
				body("providerId", this.provider, "context", body("agreementId", this.agreement), "mode", "VIDEO",
						"scheduledStart", NOW.plusSeconds(3600).toString(), "scheduledEnd",
						NOW.plusSeconds(7200).toString()),
				"ET", token(this.managerId));
		assertThat(withoutKey.status()).isEqualTo(400);
		Map<String, Object> past = call(HttpMethod.POST, BASE + "/meet-and-greets", BASE + "/meet-and-greets",
				body("providerId", this.provider, "context", body("agreementId", this.agreement), "mode", "VIDEO",
						"scheduledStart", NOW.minusSeconds(60).toString(), "scheduledEnd",
						NOW.plusSeconds(3600).toString()),
				token(this.managerId), 422, Map.of("Idempotency-Key", "test-key-" + UuidV7.next()));
		assertThat(past.get("errors")).isEqualTo(List.of(body("pointer", "/scheduledStart", "code", "in_past")));
	}

	private UUID user(String... permissions) {
		return this.identity.staffUser("test-safeguarding-" + UuidV7.next(), List.of("ET"), permissions);
	}

	private String token(UUID staffUserId) {
		return this.identity.staffToken(staffUserId, this.clock.instant());
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			String token, int status) {
		return call(method, path, contractPath, body, token, status, Map.of());
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			String token, int status, Map<String, String> headers) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, "ET", token, headers);
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		String template = contractPath.contains("?") ? contractPath.substring(0, contractPath.indexOf('?'))
				: contractPath;
		OpenApiContract.Response documented = this.contract.response(method.name(), template, status);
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

	private static Map<String, Object> body(Object... pairs) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			body.put((String) pairs[i], pairs[i + 1]);
		}
		return body;
	}

}
