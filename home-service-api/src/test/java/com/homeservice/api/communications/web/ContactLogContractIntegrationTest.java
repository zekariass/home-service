package com.homeservice.api.communications.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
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
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.fulfilment.FulfilmentTestData;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The contact log, follow-up tasks and record timelines of P1.G1-1 answer as
 * {@code contracts/openapi/modules/communications.yaml} says, over HTTP, with real records of the
 * scheduling, assignment and booking modules: a logged call with "follow-up tomorrow" creates a task
 * (Plan P1.G1), and a record's timeline shows its own status changes, its related records', its
 * contacts and its tasks, with codes only and only what the caller may see. Fake data only.
 */
@IntegrationTest
class ContactLogContractIntegrationTest {

	/** Tuesday 12 January 2027, 10:10 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-12T07:10:00Z");

	static final String VIEW_CONTACTS = "communications.view-contacts";

	static final String RECORD_CONTACTS = "communications.record-contacts";

	static final String VIEW_TIMELINES = "communications.view-timelines";

	static final String VIEW_AGREEMENTS = "scheduling.view-agreements";

	static final String VIEW_ASSIGNMENTS = "assignment.view-assignments";

	static final String VIEW_REQUESTS = "booking.view-requests";

	static final String CONTACTS = "/api/v1/admin/contacts";

	static final String TASKS = "/api/v1/admin/follow-up-tasks";

	static final String TIMELINE = "/api/v1/admin/timelines/{recordType}/{recordId}";

	static final String SUMMARY = "Example summary: called to confirm the visit time, no answer.";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	AgreementService agreements;

	@Autowired
	MarketService markets;

	@Autowired
	StatusHistory history;

	@Autowired
	JdbcClient jdbc;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityTestData identity;

	IdentityApi api;

	FulfilmentTestData visits;

	UUID occurrence;

	UUID assignment;

	UUID lead;

	String leadToken;

	final List<UUID> offerVersions = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new IdentityApi(this.port);
		this.visits = new FulfilmentTestData(this.context);
		UUID customer = UuidV7.next();
		this.occurrence = this.visits.occurrence(customer, customer, NOW.plus(Duration.ofDays(1)), Duration.ofHours(3));
		this.assignment = this.visits.team(this.occurrence, this.visits.provider(UuidV7.next(), "Example"))
			.leadAssignmentId();
		this.lead = user(VIEW_CONTACTS, RECORD_CONTACTS, VIEW_TIMELINES, VIEW_AGREEMENTS, VIEW_ASSIGNMENTS,
				VIEW_REQUESTS);
		this.leadToken = token(this.lead);
	}

	@AfterEach
	void tearDown() {
		this.jdbc.sql("DELETE FROM follow_up_tasks WHERE created_by IN (SELECT id FROM staff_users)").update();
		this.jdbc.sql("DELETE FROM communication_contacts WHERE recorded_by IN (SELECT id FROM staff_users)").update();
		if (!this.offerVersions.isEmpty()) {
			this.jdbc.sql("DELETE FROM offer_versions WHERE id IN (:ids)").param("ids", this.offerVersions).update();
		}
		this.visits.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void aLoggedCallWithAFollowUpTomorrowCreatesATaskOnTheRecordsTimeline() {
		ZoneId zone = MarketScope.call(FulfilmentTestData.ETHIOPIA, () -> this.markets.currentMarket().timeZone());
		ZonedDateTime tomorrowAtNine = NOW.atZone(zone).toLocalDate().plusDays(1).atTime(LocalTime.of(9, 0)).atZone(zone);
		String key = key();
		Map<String, Object> call = callWithFollowUp(tomorrowAtNine);

		Map<String, Object> logged = call(HttpMethod.POST, CONTACTS, CONTACTS, call, this.leadToken, 201, key);
		assertThat(logged).containsEntry("channel", "PHONE")
			.containsEntry("outcome", "NO_ANSWER")
			.containsEntry("recordedBy", this.lead.toString())
			.containsEntry("summary", SUMMARY)
			.containsEntry("recordedAt", NOW.toString());
		String taskId = (String) logged.get("followUpTaskId");
		assertThat(taskId).isNotNull();

		// A retry with the same key answers the first contact again; another body with it is refused.
		Map<String, Object> retried = call(HttpMethod.POST, CONTACTS, CONTACTS, call, this.leadToken, 201, key);
		assertThat(retried).containsEntry("id", logged.get("id")).containsEntry("followUpTaskId", taskId);
		Map<String, Object> changed = new LinkedHashMap<>(call);
		changed.put("summary", "Example: another summary");
		Map<String, Object> reused = call(HttpMethod.POST, CONTACTS, CONTACTS, changed, this.leadToken, 422, key);
		assertThat(reused).containsEntry("type", "urn:home-service:problem:idempotency-key-reused");

		Map<String, Object> mine = call(HttpMethod.GET, TASKS + "?ownerId=" + this.lead, TASKS, null, this.leadToken,
				200);
		List<Map<String, Object>> tasks = (List<Map<String, Object>>) mine.get("items");
		assertThat(tasks).singleElement()
			.satisfies(task -> assertThat(task).containsEntry("id", taskId)
				.containsEntry("status", "OPEN")
				.containsEntry("overdue", false)
				.containsEntry("sourceContactId", logged.get("id"))
				.containsEntry("dueAt", tomorrowAtNine.toInstant().toString())
				.containsEntry("timeZone", zone.getId())
				.containsEntry("ownerId", this.lead.toString())
				.containsEntry("createdByType", "STAFF")
				.containsEntry("nextAction", "Example: call back to confirm the visit time.")
				.containsEntry("lockVersion", 0));

		Map<String, Object> contacts = call(HttpMethod.GET,
				CONTACTS + "?recordType=scheduling.occurrence&recordId=" + this.occurrence, CONTACTS, null,
				this.leadToken, 200);
		assertThat((List<Map<String, Object>>) contacts.get("items")).singleElement()
			.satisfies(contact -> assertThat(contact).containsEntry("summary", SUMMARY)
				.containsEntry("followUpTaskId", taskId));

		IdentityApi.Answer timeline = this.api.exchange(HttpMethod.GET, timeline(this.occurrence), null, "ET",
				this.leadToken);
		List<Map<String, Object>> items = items(timeline, 200);
		assertThat(timeline.body()).doesNotContain(SUMMARY).doesNotContain("call back").doesNotContain("test setup");
		assertThat(items).extracting(item -> item.get("kind"))
			.contains("STATUS", "ASSIGNMENT", "CONTACT", "FOLLOW_UP_TASK");
		assertThat(timeline.json()).containsEntry("relatedRecordsTruncated", false).doesNotContainKey("nextCursor");
		assertThat(items).filteredOn(item -> "CONTACT".equals(item.get("kind")))
			.singleElement()
			.satisfies(item -> assertThat(item).containsEntry("id", logged.get("id"))
				.containsEntry("channel", "PHONE")
				.containsEntry("direction", "OUTBOUND")
				.containsEntry("outcome", "NO_ANSWER")
				.containsEntry("actorType", "STAFF")
				.containsEntry("staffUserId", this.lead.toString())
				.doesNotContainKey("summary"));
		assertThat(items).filteredOn(item -> "FOLLOW_UP_TASK".equals(item.get("kind")))
			.singleElement()
			.satisfies(item -> assertThat(item).containsEntry("toStatus", "OPEN")
				.containsEntry("event", "CREATE")
				.containsEntry("record", Map.of("recordType", "communications.follow-up-task", "recordId", taskId)));
		// The fixture's assignment history has a free-text reason: left out, and said to exist.
		assertThat(items).filteredOn(item -> "ASSIGNMENT".equals(item.get("kind")))
			.isNotEmpty()
			.allSatisfy(item -> assertThat(item).containsEntry("reasonGiven", true).doesNotContainKey("reasonCode"));
		assertThat(items).filteredOn(item -> "STATUS".equals(item.get("kind")))
			.isNotEmpty()
			.allSatisfy(item -> assertThat(item).containsEntry("record",
					Map.of("recordType", "scheduling.occurrence", "recordId", this.occurrence.toString())));
		assertThat(items).extracting(item -> (String) item.get("occurredAt"))
			.isSortedAccordingTo(java.util.Comparator.reverseOrder());

		// Page by page, the same items in the same order, none skipped or repeated.
		List<Object> paged = new ArrayList<>();
		String cursor = null;
		do {
			IdentityApi.Answer page = this.api.exchange(HttpMethod.GET,
					timeline(this.occurrence) + "?limit=2" + ((cursor != null) ? "&cursor=" + cursor : ""), null, "ET",
					this.leadToken);
			items(page, 200).forEach(item -> paged.add(item.get("id")));
			cursor = (String) page.json().get("nextCursor");
		}
		while (cursor != null);
		assertThat(paged).isEqualTo(items.stream().map(item -> item.get("id")).toList());
		assertThat(items(this.api.exchange(HttpMethod.GET, timeline(this.occurrence) + "?kind=CONTACT", null, "ET",
				this.leadToken), 200)).extracting(item -> item.get("kind")).containsOnly("CONTACT");
	}

	@Test
	void aTimelineShowsOnlyWhatTheCallerMaySee() {
		call(HttpMethod.POST, CONTACTS, CONTACTS, callWithFollowUp(NOW.plus(Duration.ofDays(1)).atZone(ZoneId.of("UTC"))),
				this.leadToken, 201, key());

		// The record's own view permission is needed: without scheduling's, the visit does not exist.
		call(HttpMethod.GET, timeline(this.occurrence), TIMELINE, null,
				token(user(VIEW_TIMELINES, VIEW_CONTACTS, VIEW_ASSIGNMENTS)), 404);
		call(HttpMethod.GET, CONTACTS + "?recordType=scheduling.occurrence&recordId=" + this.occurrence, CONTACTS, null,
				token(user(VIEW_CONTACTS, VIEW_ASSIGNMENTS)), 404);

		// Without assignment's permission its items are left out, and without view-contacts the contacts and tasks.
		List<Map<String, Object>> items = items(this.api.exchange(HttpMethod.GET, timeline(this.occurrence), null, "ET",
				token(user(VIEW_TIMELINES, VIEW_AGREEMENTS))), 200);
		assertThat(items).isNotEmpty().extracting(item -> item.get("kind")).containsOnly("STATUS");

		// Without the operation's permission: 403; another market: the record does not exist there.
		call(HttpMethod.GET, timeline(this.occurrence), TIMELINE, null, token(user(VIEW_AGREEMENTS)), 403);
		UUID inUganda = this.identity.staffUser("test-contacts-" + UuidV7.next(), List.of("ET", "UG"), VIEW_TIMELINES,
				VIEW_AGREEMENTS);
		IdentityApi.Answer uganda = this.api.exchange(HttpMethod.GET, timeline(this.occurrence), null, "UG",
				token(inUganda));
		assertThat(uganda.status()).isEqualTo(404);

		// A record type without a source is refused (fail closed); one the contract does not name is a 400.
		call(HttpMethod.GET, "/api/v1/admin/timelines/customer.customer/" + UuidV7.next(), TIMELINE, null,
				this.leadToken, 404);
		assertThat(this.api.exchange(HttpMethod.GET, "/api/v1/admin/timelines/ledger.transaction/" + UuidV7.next(),
				null, "ET", this.leadToken).status()).isEqualTo(400);
		assertThat(this.api.exchange(HttpMethod.GET, timeline(this.occurrence), null, null, this.leadToken).status())
			.isEqualTo(400);
	}

	@Test
	@SuppressWarnings("unchecked")
	void aRequestsTimelineShowsItsOfferAndTheAgreementItBecame() {
		UUID agreement = MarketScope.call(FulfilmentTestData.ETHIOPIA, () -> this.agreements.occurrence(this.occurrence))
			.agreementId();
		UUID offer = this.jdbc.sql("SELECT offer_id FROM agreements WHERE id = :id")
			.param("id", agreement)
			.query(UUID.class)
			.single();
		UUID request = this.jdbc.sql("SELECT request_id FROM offers WHERE id = :id")
			.param("id", offer)
			.query(UUID.class)
			.single();
		UUID version = acceptedOfferVersion(offer, agreement);

		List<Map<String, Object>> items = items(this.api.exchange(HttpMethod.GET,
				"/api/v1/admin/timelines/booking.request/" + request, null, "ET", this.leadToken), 200);

		assertThat(items).filteredOn(item -> "OFFER".equals(item.get("kind")))
			.singleElement()
			.satisfies(item -> assertThat((Map<String, Object>) item.get("record")).containsEntry("recordId",
					version.toString()));
		assertThat(items).filteredOn(item -> "OTHER".equals(item.get("kind")))
			.isNotEmpty()
			.allSatisfy(item -> assertThat(item).containsEntry("record",
					Map.of("recordType", "scheduling.agreement", "recordId", agreement.toString())));
		call(HttpMethod.GET, "/api/v1/admin/timelines/booking.request/" + request, TIMELINE, null,
				token(user(VIEW_TIMELINES, VIEW_AGREEMENTS)), 404);
	}

	@Test
	@SuppressWarnings("unchecked")
	void aTaskIsReassignedAndCompletedWithItsLockVersion() {
		UUID colleague = user(RECORD_CONTACTS);
		Map<String, Object> created = call(HttpMethod.POST, TASKS, TASKS,
				body("record", occurrenceRef(), "nextAction", "Example: confirm the new visit time.", "dueAt",
						NOW.plus(Duration.ofHours(1)).toString(), "ownerId", colleague),
				this.leadToken, 201, key());
		assertThat(created).containsEntry("status", "OPEN")
			.containsEntry("ownerId", colleague.toString())
			.containsEntry("createdBy", this.lead.toString())
			.doesNotContainKey("sourceContactId");
		String path = TASKS + "/" + created.get("id");

		Map<String, Object> ineligible = call(HttpMethod.POST, path + "/owner", TASKS + "/{taskId}/owner",
				body("lockVersion", 0, "ownerId", user(VIEW_CONTACTS)), this.leadToken, 422);
		assertThat(ineligible.get("errors")).isEqualTo(List.of(body("pointer", "/ownerId", "code", "owner_not_eligible")));
		Map<String, Object> stale = call(HttpMethod.POST, path + "/owner", TASKS + "/{taskId}/owner",
				body("lockVersion", 7, "ownerId", this.lead), this.leadToken, 409);
		assertThat(stale).containsEntry("type", "urn:home-service:problem:concurrent-change");
		Map<String, Object> reassigned = call(HttpMethod.POST, path + "/owner", TASKS + "/{taskId}/owner",
				body("lockVersion", 0, "ownerId", this.lead), this.leadToken, 200);
		assertThat(reassigned).containsEntry("ownerId", this.lead.toString())
			.containsEntry("reassignedBy", this.lead.toString())
			.containsEntry("status", "OPEN")
			.containsEntry("lockVersion", 1);

		// Overdue once its due time has passed: a fact, not a status.
		this.clock.fixAt(NOW.plus(Duration.ofHours(2)));
		this.leadToken = token(this.lead);
		Map<String, Object> overdue = call(HttpMethod.GET, TASKS + "?overdue=true", TASKS, null, this.leadToken, 200);
		assertThat((List<Map<String, Object>>) overdue.get("items")).extracting(task -> task.get("id"))
			.containsExactly(created.get("id"));
		assertThat((List<Map<String, Object>>) overdue.get("items")).singleElement()
			.satisfies(task -> assertThat(task).containsEntry("overdue", true));

		Map<String, Object> completed = call(HttpMethod.POST, path + "/completion", TASKS + "/{taskId}/completion",
				body("lockVersion", 1, "note", "Example: the customer confirmed the time."), this.leadToken, 200);
		assertThat(completed).containsEntry("status", "COMPLETED")
			.containsEntry("completedBy", this.lead.toString())
			.containsEntry("completionNote", "Example: the customer confirmed the time.")
			.containsEntry("overdue", false);
		Map<String, Object> again = call(HttpMethod.POST, path + "/completion", TASKS + "/{taskId}/completion",
				body("lockVersion", completed.get("lockVersion")), this.leadToken, 409);
		assertThat(again).containsEntry("type", "urn:home-service:problem:follow-up-task-state-conflict");
		call(HttpMethod.POST, path + "/owner", TASKS + "/{taskId}/owner",
				body("lockVersion", completed.get("lockVersion"), "ownerId", this.lead), this.leadToken, 409);

		assertThat((List<?>) call(HttpMethod.GET, TASKS, TASKS, null, this.leadToken, 200).get("items")).isEmpty();
		assertThat((List<Map<String, Object>>) call(HttpMethod.GET,
				TASKS + "?status=COMPLETED&recordType=scheduling.occurrence&recordId=" + this.occurrence, TASKS, null,
				this.leadToken, 200).get("items")).extracting(task -> task.get("id")).containsExactly(created.get("id"));
		List<StatusHistoryEntry> history = MarketScope.call(FulfilmentTestData.ETHIOPIA,
				() -> this.history.timeline(FulfilmentTestData.ETHIOPIA, "communications.follow-up-task",
						UUID.fromString((String) created.get("id"))));
		assertThat(history).extracting(StatusHistoryEntry::newStatus).containsExactly("OPEN", "COMPLETED");
		assertThat(history).extracting(StatusHistoryEntry::reason).containsOnlyNulls();

		// A task of a record the caller may not see does not exist for them.
		call(HttpMethod.POST, path + "/completion", TASKS + "/{taskId}/completion", body("lockVersion", 2),
				token(user(VIEW_CONTACTS, RECORD_CONTACTS)), 404);
		Map<String, Object> onlyOne = call(HttpMethod.GET, TASKS + "?recordType=scheduling.occurrence", TASKS, null,
				this.leadToken, 422);
		assertThat(onlyOne.get("errors"))
			.isEqualTo(List.of(body("pointer", "/recordId", "code", "record_type_and_id_required")));
	}

	@Test
	void unacceptableContactsAreRefusedWithEveryProblem() {
		Map<String, Object> note = call(HttpMethod.POST, CONTACTS, CONTACTS,
				body("record", occurrenceRef(), "channel", "NOTE", "outcome", "REACHED", "occurredAt", NOW.toString()),
				this.leadToken, 422, key());
		assertThat(note.get("errors")).isEqualTo(List.of(body("pointer", "/outcome", "code", "not_allowed_for_note"),
				body("pointer", "/summary", "code", "summary_required")));

		Map<String, Object> call = callWithFollowUp(NOW.minus(Duration.ofMinutes(1)).atZone(ZoneId.of("UTC")));
		call.put("occurredAt", NOW.plus(Duration.ofMinutes(5)).toString());
		call.remove("direction");
		Map<String, Object> wrong = call(HttpMethod.POST, CONTACTS, CONTACTS, call, this.leadToken, 422, key());
		assertThat(wrong.get("errors")).isEqualTo(List.of(body("pointer", "/occurredAt", "code", "in_future"),
				body("pointer", "/direction", "code", "direction_required"),
				body("pointer", "/followUp/dueAt", "code", "due_in_past")));

		// A status change of the record's own timeline may be linked; one of another record may not.
		UUID assignmentEntry = MarketScope
			.call(FulfilmentTestData.ETHIOPIA,
					() -> this.history.timeline(FulfilmentTestData.ETHIOPIA, "assignment.assignment", this.assignment))
			.getLast()
			.id();
		Map<String, Object> linked = body("record", occurrenceRef(), "channel", "PHONE", "direction", "INBOUND",
				"participant", body("type", "PROVIDER", "id", UuidV7.next()), "outcome", "PROVIDER_ACCEPTED",
				"occurredAt", NOW.toString(), "statusHistoryEntryId", assignmentEntry);
		assertThat(call(HttpMethod.POST, CONTACTS, CONTACTS, linked, this.leadToken, 201, key()))
			.containsEntry("statusHistoryEntryId", assignmentEntry.toString())
			.doesNotContainKey("followUpTaskId");
		linked.put("statusHistoryEntryId", UuidV7.next());
		Map<String, Object> unlinked = call(HttpMethod.POST, CONTACTS, CONTACTS, linked, this.leadToken, 422, key());
		assertThat(unlinked.get("errors"))
			.isEqualTo(List.of(body("pointer", "/statusHistoryEntryId", "code", "status_change_not_of_record")));

		// Shape, permission and record are checked before the input's rules.
		assertThat(this.api.exchange(HttpMethod.POST, CONTACTS, linked, "ET", this.leadToken).status()).isEqualTo(400);
		Map<String, Object> unknown = new LinkedHashMap<>(linked);
		unknown.put("phoneNumber", "+10000000000");
		assertThat(this.api.exchange(HttpMethod.POST, CONTACTS, unknown, "ET", this.leadToken,
				Map.of("Idempotency-Key", key())).status()).isEqualTo(400);
		call(HttpMethod.POST, CONTACTS, CONTACTS, linked, token(user(VIEW_CONTACTS, VIEW_AGREEMENTS)), 403, key());
		call(HttpMethod.POST, CONTACTS, CONTACTS,
				body("record", body("recordType", "customer.customer", "recordId", UuidV7.next()), "channel", "NOTE",
						"occurredAt", NOW.toString(), "summary", "Example note"),
				this.leadToken, 404, key());
	}

	private Map<String, Object> callWithFollowUp(ZonedDateTime dueAt) {
		return body("record", occurrenceRef(), "channel", "PHONE", "direction", "OUTBOUND", "participant",
				body("type", "CUSTOMER", "id", UuidV7.next()), "outcome", "NO_ANSWER", "occurredAt",
				NOW.minus(Duration.ofMinutes(5)).toString(), "summary", SUMMARY, "followUp",
				body("nextAction", "Example: call back to confirm the visit time.", "dueAt",
						dueAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)));
	}

	private Map<String, Object> occurrenceRef() {
		return body("recordType", "scheduling.occurrence", "recordId", this.occurrence);
	}

	private String timeline(UUID occurrenceId) {
		return "/api/v1/admin/timelines/scheduling.occurrence/" + occurrenceId;
	}

	/** An ACCEPTED offer version of the fixture's offer, with its status history (booking's row, by SQL). */
	private UUID acceptedOfferVersion(UUID offerId, UUID agreementId) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				insert into offer_versions (id, market_id, offer_id, number, status, agreement_kind, service_code,
				    variant_code, schedule, time_zone, form_number, form_version_id, answers, conditions,
				    price_snapshot_id, inclusions, exclusions, policies, provider_arrangement, created_by_staff_id,
				    accepted_at, agreement_id, invoice_id, version, created_at, updated_at)
				values (:id, :market, :offer, 1, 'ACCEPTED', 'ONE_TIME_ORDER', 'house-cleaning', 'deep', '{}',
				    'Africa/Addis_Ababa', 1, :any, '{}', '', :any, '[]', '[]', '[]', 'TO_BE_ASSIGNED', :any, :now,
				    :agreement, :any, 0, :now, :now)""")
			.param("id", id)
			.param("market", FulfilmentTestData.ETHIOPIA)
			.param("offer", offerId)
			.param("any", UuidV7.next())
			.param("agreement", agreementId)
			.param("now", java.sql.Timestamp.from(NOW))
			.update();
		this.offerVersions.add(id);
		MarketScope.run(FulfilmentTestData.ETHIOPIA, () -> this.context
			.getBean(org.springframework.transaction.support.TransactionTemplate.class)
			.executeWithoutResult(tx -> this.history.recordTransition(new StatusChange("booking.offer-version", id,
					FulfilmentTestData.ETHIOPIA, null, "ACCEPTED", "TEST_SETUP",
					Actor.staff(this.lead.toString()), "test", null, NOW))));
		return id;
	}

	@SuppressWarnings("unchecked")
	private List<Map<String, Object>> items(IdentityApi.Answer answer, int status) {
		assertThat(answer.status()).as(answer.body()).isEqualTo(status);
		checkContract(HttpMethod.GET, TIMELINE, status, answer);
		return (List<Map<String, Object>>) answer.json().get("items");
	}

	private UUID user(String... permissions) {
		return this.identity.staffUser("test-contacts-" + UuidV7.next(), List.of("ET"), permissions);
	}

	private String token(UUID staffUserId) {
		return this.identity.staffToken(staffUserId, this.clock.instant());
	}

	private static String key() {
		return "test-key-" + UuidV7.next();
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			String token, int status) {
		return call(method, path, contractPath, body, token, status, null);
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			String token, int status, @Nullable String idempotencyKey) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, "ET", token,
				(idempotencyKey != null) ? Map.of("Idempotency-Key", idempotencyKey) : Map.of());
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		checkContract(method, contractPath, status, answer);
		return answer.json();
	}

	private void checkContract(HttpMethod method, String contractPath, int status, IdentityApi.Answer answer) {
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header))
			.as(header)
			.isNotNull());
		Object parsed = JsonMapper.shared().readValue(answer.body(), Object.class);
		assertThat(this.contract.violations(parsed, documented.schema(answer.contentType())))
			.as(method + " " + contractPath + ": " + answer.body())
			.isEmpty();
	}

	private static Map<String, Object> body(Object... pairs) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			body.put((String) pairs[i], pairs[i + 1]);
		}
		return body;
	}

}
