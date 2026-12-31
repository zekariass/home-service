package com.homeservice.api.fulfilment.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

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
import com.homeservice.api.fulfilment.FulfilmentTestData;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The visit-day operations of P1.E1a answer as {@code contracts/openapi/modules/fulfilment.yaml}
 * says, over HTTP: statuses, the documented headers ({@code Cache-Control: no-store} on the check-in
 * code and the exact coordinates, {@code Retry-After} on a lock), bodies with no missing and no
 * undocumented fields, the rating withheld without its permission, and the problems.
 */
@IntegrationTest
class FulfilmentContractIntegrationTest {

	/** Wednesday 1 June 2033, 09:00 in Addis Ababa. */
	static final Instant START = Instant.parse("2033-06-01T06:00:00Z");

	static final String CODE = "/api/v1/visits/{occurrenceId}/check-in-code";

	static final String MY_VISIT = "/api/v1/provider/visits/{occurrenceId}";

	static final String ADMIN_VISIT = "/api/v1/admin/visits/{occurrenceId}";

	static final String[] STAFF = { "fulfilment.view-visits", "fulfilment.manage-visits",
			"fulfilment.view-gps-fixes" };

	private static final AtomicInteger PHONES = new AtomicInteger((int) (System.nanoTime() % 5_000));

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityTestData identity;

	IdentityApi api;

	FulfilmentTestData data;

	String customerPhone;

	UUID customerId;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new IdentityApi(this.port);
		this.data = new FulfilmentTestData(this.context);
		this.customerPhone = phone();
		this.customerId = UUID.fromString((String) this.api.me(accountToken(this.customerPhone, "CUSTOMER"))
			.json()
			.get("id"));
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void theVisitDayAnswersAsTheContractSays() {
		UUID occurrence = this.data.occurrence(this.customerId, this.customerId, START, Duration.ofHours(3));
		UUID locked = this.data.occurrence(this.customerId, this.customerId, START, Duration.ofHours(3));
		UUID byStaff = this.data.occurrence(this.customerId, this.customerId, START, Duration.ofHours(3));
		this.clock.fixAt(START.minus(Duration.ofMinutes(10)));
		String provider = accountToken(phone(), "PROVIDER");
		UUID account = UUID.fromString((String) this.api.me(provider).json().get("id"));
		UUID lead = this.data.provider(account, "Lead");
		for (UUID visit : List.of(occurrence, locked, byStaff)) {
			this.data.team(visit, lead);
			this.data.confirm(visit);
		}
		String customer = accountToken(this.customerPhone, "CUSTOMER");
		String staff = staffToken(STAFF);
		String noGps = staffToken("fulfilment.view-visits");

		// The customer's code, never cached.
		Map<String, Object> code = call(HttpMethod.GET, "/api/v1/visits/" + occurrence + "/check-in-code", CODE, null,
				null, customer, 200);
		assertThat(code).containsKeys("code", "qrValue", "validFrom", "validUntil").doesNotContainKey("disabled");
		call(HttpMethod.GET, "/api/v1/visits/" + occurrence + "/check-in-code", CODE, null, null, provider, 403);

		// The provider's visit day.
		String visit = "/api/v1/provider/visits/" + occurrence;
		Map<String, Object> mine = call(HttpMethod.GET, visit, MY_VISIT, null, null, provider, 200);
		assertThat(mine).containsEntry("occurrenceStatus", "PROVIDER_CONFIRMED")
			.containsEntry("role", "LEAD")
			.containsEntry("allowedActions", List.of("DEPART", "CHECK_IN"));
		String wrong = String.format("%04d", (Integer.parseInt((String) code.get("code")) + 1) % 10_000);
		call(HttpMethod.POST, visit + "/check-in", MY_VISIT + "/check-in", body("method", "CODE", "code", wrong), null,
				provider, 400);
		call(HttpMethod.POST, visit + "/check-in", MY_VISIT + "/check-in",
				body("method", "CODE", "code", wrong, "extra", true), key(), provider, 400);
		call(HttpMethod.POST, visit + "/check-in", MY_VISIT + "/check-in", body("method", "CODE", "code", wrong), key(),
				provider, 422);
		call(HttpMethod.POST, visit + "/check-in", MY_VISIT + "/check-in", body("method", "CODE", "code", wrong), key(),
				customer, 403);
		Map<String, Object> arrived = call(HttpMethod.POST, visit + "/check-in", MY_VISIT + "/check-in",
				body("method", "CODE", "code", code.get("code")), key(), provider, 200);
		assertThat(arrived).containsEntry("occurrenceStatus", "ARRIVED")
			.containsEntry("checkIn", body("method", "CODE", "checkedInAt", START.minus(Duration.ofMinutes(10)).toString(),
					"verification", "VERIFIED"));
		call(HttpMethod.POST, visit + "/check-in", MY_VISIT + "/check-in",
				body("method", "CODE", "code", code.get("code")), key(), provider, 409);
		call(HttpMethod.GET, "/api/v1/visits/" + occurrence + "/check-in-code", CODE, null, null, customer, 409);
		call(HttpMethod.POST, visit + "/start", MY_VISIT + "/start", body(), key(), provider, 200);
		Map<String, Object> completed = call(HttpMethod.POST, visit + "/completion", MY_VISIT + "/completion",
				body("noteForCustomer", "All rooms done", "photoIds", List.of()), key(), provider, 200);
		assertThat(completed).containsEntry("occurrenceStatus", "COMPLETED").containsEntry("allowedActions", List.of());
		call(HttpMethod.POST, visit + "/completion", MY_VISIT + "/completion",
				body("photoIds", List.of(UUID.randomUUID().toString())), key(), provider, 409);

		// Staff see the visit, the rating withheld without its permission.
		Map<String, Object> seen = call(HttpMethod.GET, "/api/v1/admin/visits/" + occurrence, ADMIN_VISIT, null, "ET",
				staff, 200);
		assertThat(seen).containsEntry("withheld", List.of("RATING"))
			.containsEntry("noAccessReports", List.of())
			.containsEntry("completionPhotoConsent", body("granted", false));
		assertThat((List<Map<String, Object>>) seen.get("assignments")).singleElement()
			.satisfies(member -> assertThat(member).containsEntry("attendance", "PRESENT"));
		call(HttpMethod.GET, "/api/v1/admin/visits/" + occurrence, ADMIN_VISIT, null, null, staff, 400);
		call(HttpMethod.GET, "/api/v1/admin/visits/" + occurrence, ADMIN_VISIT, null, "ET", provider, 403);
		Map<String, Object> fixes = call(HttpMethod.GET, "/api/v1/admin/visits/" + occurrence + "/gps-fixes",
				ADMIN_VISIT + "/gps-fixes", null, "ET", staff, 200);
		assertThat(fixes).containsEntry("items", List.of());
		call(HttpMethod.GET, "/api/v1/admin/visits/" + occurrence + "/gps-fixes", ADMIN_VISIT + "/gps-fixes", null,
				"ET", noGps, 403);

		// Wrong codes lock the visit: 429 with Retry-After, and an alert staff take and resolve.
		String lockedVisit = "/api/v1/provider/visits/" + locked;
		for (int attempt = 1; attempt <= 5; attempt++) {
			call(HttpMethod.POST, lockedVisit + "/check-in", MY_VISIT + "/check-in",
					body("method", "CODE", "code", wrongFor(locked, customer)), key(), provider, 422);
		}
		IdentityApi.Answer tooMany = this.api.exchange(HttpMethod.POST, lockedVisit + "/check-in",
				body("method", "CODE", "code", wrongFor(locked, customer)), null, provider,
				Map.of("Idempotency-Key", key()));
		assertThat(tooMany.status()).isEqualTo(429);
		assertThat(tooMany.headers().getFirst("Retry-After")).isEqualTo("900");
		call(HttpMethod.POST, lockedVisit + "/check-in", MY_VISIT + "/check-in",
				body("method", "CODE", "code", wrongFor(locked, customer)), key(), provider, 429);
		Map<String, Object> lockedSeen = call(HttpMethod.GET, "/api/v1/admin/visits/" + locked, ADMIN_VISIT, null, "ET",
				staff, 200);
		Map<String, Object> alert = ((List<Map<String, Object>>) lockedSeen.get("alerts")).getFirst();
		assertThat(alert).containsEntry("kind", "CHECK_IN_CODE_LOCKED").containsEntry("status", "OPEN");
		assertThat((Map<String, Object>) lockedSeen.get("checkInAttempts")).containsEntry("wrongAttempts", 5)
			.containsEntry("codeCheckInDisabled", false)
			.containsKey("lockedUntil");
		String alerts = "/api/v1/admin/visit-alerts/" + alert.get("id");
		Map<String, Object> taken = call(HttpMethod.POST, alerts + "/acknowledgement",
				"/api/v1/admin/visit-alerts/{alertId}/acknowledgement", body("lockVersion", alert.get("lockVersion")),
				"ET", staff, 200);
		assertThat(taken).containsEntry("status", "ACKNOWLEDGED");
		call(HttpMethod.POST, alerts + "/resolution", "/api/v1/admin/visit-alerts/{alertId}/resolution",
				body("lockVersion", taken.get("lockVersion"), "outcome", "REPLACEMENT_ARRANGED"), "ET", staff, 422);
		Map<String, Object> resolved = call(HttpMethod.POST, alerts + "/resolution",
				"/api/v1/admin/visit-alerts/{alertId}/resolution",
				body("lockVersion", taken.get("lockVersion"), "outcome", "CUSTOMER_CONTACTED", "note", "Called"), "ET",
				staff, 200);
		assertThat(resolved).containsEntry("status", "RESOLVED").containsEntry("outcome", "CUSTOMER_CONTACTED");

		// Staff record what operations confirmed.
		String admin = "/api/v1/admin/visits/" + byStaff;
		Map<String, Object> before = call(HttpMethod.GET, admin, ADMIN_VISIT, null, "ET", staff, 200);
		call(HttpMethod.POST, admin + "/check-in", ADMIN_VISIT + "/check-in",
				body("lockVersion", ((Number) before.get("lockVersion")).longValue() + 1, "arrivedAt",
						START.minus(Duration.ofMinutes(12)).toString(), "confirmedThrough", "CALL_WITH_CUSTOMER", "note",
						"Customer confirmed"),
				"ET", staff, 409);
		Map<String, Object> checkedIn = call(HttpMethod.POST, admin + "/check-in", ADMIN_VISIT + "/check-in",
				body("lockVersion", before.get("lockVersion"), "arrivedAt", START.minus(Duration.ofMinutes(12)).toString(),
						"confirmedThrough", "CALL_WITH_CUSTOMER", "note", "Customer confirmed"),
				"ET", staff, 200);
		assertThat((Map<String, Object>) checkedIn.get("checkIn")).containsEntry("method", "OPERATIONS")
			.containsEntry("confirmedThrough", "CALL_WITH_CUSTOMER")
			.doesNotContainKey("gps");
		call(HttpMethod.POST, admin + "/progress", ADMIN_VISIT + "/progress",
				body("lockVersion", checkedIn.get("lockVersion"), "event", "START", "occurredAt",
						START.minus(Duration.ofMinutes(11)).toString(), "note", "Provider called"),
				"ET", noGps, 403);
		Map<String, Object> started = call(HttpMethod.POST, admin + "/progress", ADMIN_VISIT + "/progress",
				body("lockVersion", checkedIn.get("lockVersion"), "event", "START", "occurredAt",
						START.minus(Duration.ofMinutes(11)).toString(), "note", "Provider called"),
				"ET", staff, 200);
		assertThat(started).containsEntry("occurrenceStatus", "IN_PROGRESS");
		call(HttpMethod.POST, admin + "/check-in-verification", ADMIN_VISIT + "/check-in-verification",
				body("lockVersion", started.get("lockVersion"), "decision", "VERIFY", "note", "Fine"), "ET", staff, 409);

		// A no-show once the alert time has passed (the provider's own visit, still not checked in).
		this.clock.fixAt(START.plus(Duration.ofMinutes(16)));
		String later = staffToken(STAFF);
		Map<String, Object> notCheckedIn = call(HttpMethod.GET, "/api/v1/admin/visits/" + locked, ADMIN_VISIT, null,
				"ET", later, 200);
		Map<String, Object> missed = call(HttpMethod.POST, "/api/v1/admin/visits/" + locked + "/missed",
				ADMIN_VISIT + "/missed", body("lockVersion", notCheckedIn.get("lockVersion"), "note", "No show"), "ET",
				later, 200);
		assertThat(missed).containsEntry("occurrenceStatus", "MISSED");
	}

	@Test
	@SuppressWarnings("unchecked")
	void theCustomersVisitRatingsAndNoAccessAnswerAsTheContractSays() {
		UUID occurrence = this.data.occurrence(this.customerId, this.customerId, START, Duration.ofHours(3));
		UUID unreachable = this.data.occurrence(this.customerId, this.customerId, START, Duration.ofHours(3));
		this.clock.fixAt(START.minus(Duration.ofMinutes(10)));
		String providerPhone = phone();
		String provider = accountToken(providerPhone, "PROVIDER");
		UUID account = UUID.fromString((String) this.api.me(provider).json().get("id"));
		UUID lead = this.data.provider(account, "Lead");
		for (UUID visit : List.of(occurrence, unreachable)) {
			this.data.team(visit, lead);
			this.data.confirm(visit);
		}
		String customer = accountToken(this.customerPhone, "CUSTOMER");
		String raters = staffToken("fulfilment.view-ratings", "fulfilment.moderate-ratings");
		String viewer = staffToken("fulfilment.view-ratings");

		// The customer's visit, and consent to completion photos (configured for the service in the test
		// profile).
		String mine = "/api/v1/visits/" + occurrence;
		Map<String, Object> visit = call(HttpMethod.GET, mine, "/api/v1/visits/{occurrenceId}", null, null, customer,
				200);
		assertThat(visit).containsEntry("occurrenceStatus", "PROVIDER_CONFIRMED")
			.containsEntry("completionPhotoConsent", body("granted", false));
		call(HttpMethod.GET, mine, "/api/v1/visits/{occurrenceId}", null, null, provider, 403);
		call(HttpMethod.GET, "/api/v1/visits/" + UUID.randomUUID(), "/api/v1/visits/{occurrenceId}", null, null,
				customer, 404);
		Map<String, Object> consent = call(HttpMethod.PUT, mine + "/photo-consent",
				"/api/v1/visits/{occurrenceId}/photo-consent", body("granted", true), null, customer, 200);
		assertThat(consent).containsEntry("granted", true).containsKey("decidedAt");
		call(HttpMethod.PUT, mine + "/photo-consent", "/api/v1/visits/{occurrenceId}/photo-consent",
				body("granted", true, "extra", true), null, customer, 400);
		call(HttpMethod.GET, mine + "/completion", "/api/v1/visits/{occurrenceId}/completion", null, null, customer,
				409);
		call(HttpMethod.POST, mine + "/completion-confirmation", "/api/v1/visits/{occurrenceId}/completion-confirmation",
				null, null, customer, 409);

		// The provider's day.
		Map<String, Object> day = call(HttpMethod.GET, "/api/v1/provider/visits?date=2033-06-01",
				"/api/v1/provider/visits", null, null, provider, 200);
		assertThat((List<Map<String, Object>>) day.get("items")).extracting(item -> item.get("occurrenceId"))
			.containsExactlyInAnyOrder(occurrence.toString(), unreachable.toString());
		assertThat(call(HttpMethod.GET, "/api/v1/provider/visits?date=2033-06-02", "/api/v1/provider/visits", null,
				null, provider, 200))
			.containsEntry("items", List.of());
		call(HttpMethod.GET, "/api/v1/provider/visits?date=June", "/api/v1/provider/visits", null, null, provider, 400);
		call(HttpMethod.GET, "/api/v1/provider/visits", "/api/v1/provider/visits", null, null, customer, 403);

		// The visit is done; the customer sees the completion and confirms it.
		String code = (String) call(HttpMethod.GET, mine + "/check-in-code", CODE, null, null, customer, 200).get("code");
		String providerVisit = "/api/v1/provider/visits/" + occurrence;
		call(HttpMethod.POST, providerVisit + "/check-in", MY_VISIT + "/check-in", body("method", "CODE", "code", code),
				key(), provider, 200);
		call(HttpMethod.POST, providerVisit + "/start", MY_VISIT + "/start", body(), key(), provider, 200);
		call(HttpMethod.POST, providerVisit + "/completion", MY_VISIT + "/completion",
				body("noteForCustomer", "All rooms done", "photoIds", List.of()), key(), provider, 200);
		Map<String, Object> completion = call(HttpMethod.GET, mine + "/completion",
				"/api/v1/visits/{occurrenceId}/completion", null, null, customer, 200);
		assertThat(completion).containsEntry("photos", List.of()).doesNotContainKey("customerConfirmedAt");
		Map<String, Object> confirmed = call(HttpMethod.POST, mine + "/completion-confirmation",
				"/api/v1/visits/{occurrenceId}/completion-confirmation", null, null, customer, 200);
		assertThat(confirmed).containsEntry("occurrenceStatus", "COMPLETED");
		assertThat((Map<String, Object>) confirmed.get("rating")).containsEntry("rated", false)
			.containsEntry("canRate", true);
		call(HttpMethod.PUT, mine + "/photo-consent", "/api/v1/visits/{occurrenceId}/photo-consent",
				body("granted", true), null, customer, 409);

		// The customer rates once.
		String rating = mine + "/rating";
		call(HttpMethod.GET, rating, "/api/v1/visits/{occurrenceId}/rating", null, null, customer, 404);
		call(HttpMethod.POST, rating, "/api/v1/visits/{occurrenceId}/rating", body("overall", 4), null, customer, 400);
		call(HttpMethod.POST, rating, "/api/v1/visits/{occurrenceId}/rating", body("overall", 6), key(), customer, 400);
		call(HttpMethod.POST, rating, "/api/v1/visits/{occurrenceId}/rating",
				body("overall", 4, "aspects", List.of(body("code", "no-such-aspect", "score", 4))), key(), customer, 422);
		call(HttpMethod.POST, rating, "/api/v1/visits/{occurrenceId}/rating", body("overall", 4), key(), provider, 403);
		Map<String, Object> rated = call(HttpMethod.POST, rating, "/api/v1/visits/{occurrenceId}/rating",
				body("overall", 4, "aspects", List.of(body("code", "quality", "score", 5)), "feedback", "Example feedback"),
				key(), customer, 201);
		assertThat(rated).containsEntry("overall", 4).containsEntry("feedback", "Example feedback");
		call(HttpMethod.POST, rating, "/api/v1/visits/{occurrenceId}/rating", body("overall", 2), key(), customer, 409);
		assertThat(call(HttpMethod.GET, rating, "/api/v1/visits/{occurrenceId}/rating", null, null, customer, 200))
			.isEqualTo(rated);

		// The provider sees only the published summary, never the rating.
		Map<String, Object> summary = call(HttpMethod.GET, "/api/v1/provider/rating-summary",
				"/api/v1/provider/rating-summary", null, null, provider, 200);
		assertThat(summary).doesNotContainKeys("overall", "feedback");
		call(HttpMethod.GET, "/api/v1/provider/rating-summary", "/api/v1/provider/rating-summary", null, null, customer,
				403);

		// Staff list and moderate.
		Map<String, Object> page = call(HttpMethod.GET, "/api/v1/admin/ratings?limit=10&providerId=" + lead,
				"/api/v1/admin/ratings", null, "ET", viewer, 200);
		Map<String, Object> listed = ((List<Map<String, Object>>) page.get("items")).getFirst();
		assertThat(listed).containsEntry("id", rated.get("id"))
			.containsEntry("visibility", "VISIBLE")
			.containsEntry("providerIds", List.of(lead.toString()));
		call(HttpMethod.GET, "/api/v1/admin/ratings?cursor=not-a-cursor", "/api/v1/admin/ratings", null, "ET", viewer,
				400);
		call(HttpMethod.GET, "/api/v1/admin/ratings?maxOverall=6", "/api/v1/admin/ratings", null, "ET", viewer, 400);
		call(HttpMethod.GET, "/api/v1/admin/ratings", "/api/v1/admin/ratings", null, "ET", provider, 403);
		String moderation = "/api/v1/admin/ratings/" + rated.get("id") + "/moderation";
		String template = "/api/v1/admin/ratings/{ratingId}/moderation";
		call(HttpMethod.POST, moderation, template,
				body("lockVersion", listed.get("lockVersion"), "action", "HIDE", "reason", "ABUSIVE"), "ET", viewer, 403);
		call(HttpMethod.POST, moderation, template,
				body("lockVersion", ((Number) listed.get("lockVersion")).longValue() + 1, "action", "HIDE", "reason",
						"ABUSIVE"),
				"ET", raters, 409);
		Map<String, Object> hidden = call(HttpMethod.POST, moderation, template,
				body("lockVersion", listed.get("lockVersion"), "action", "HIDE", "reason", "ABUSIVE", "note", "Reviewed"),
				"ET", raters, 200);
		assertThat(hidden).containsEntry("visibility", "HIDDEN");
		call(HttpMethod.POST, moderation, template,
				body("lockVersion", hidden.get("lockVersion"), "action", "HIDE", "reason", "ABUSIVE"), "ET", raters, 409);
		call(HttpMethod.POST, "/api/v1/admin/ratings/" + UUID.randomUUID() + "/moderation", template,
				body("lockVersion", 0, "action", "HIDE", "reason", "ABUSIVE"), "ET", raters, 404);

		// The lead cannot get in: a report from the no-access time, which staff confirm.
		this.clock.fixAt(START.plus(Duration.ofMinutes(20)));
		String lateProvider = accountToken(providerPhone, "PROVIDER");
		String decider = staffToken("fulfilment.view-visits", "fulfilment.decide-no-access");
		String noDecide = staffToken(STAFF);
		String report = "/api/v1/provider/visits/" + unreachable + "/no-access-report";
		call(HttpMethod.POST, report, MY_VISIT + "/no-access-report", body("reason", "NO_ONE_HOME"), null, lateProvider,
				400);
		call(HttpMethod.POST, report, MY_VISIT + "/no-access-report", body("reason", "NO_ONE_HOME"), key(),
				accountToken(this.customerPhone, "CUSTOMER"), 403);
		Map<String, Object> reported = call(HttpMethod.POST, report, MY_VISIT + "/no-access-report",
				body("reason", "NO_ONE_HOME", "note", "Rang the bell twice"), key(), lateProvider, 200);
		assertThat(reported).containsEntry("occurrenceStatus", "PROVIDER_CONFIRMED");
		assertThat((Map<String, Object>) reported.get("noAccessReport")).containsEntry("decision", "PENDING");
		call(HttpMethod.POST, report, MY_VISIT + "/no-access-report", body("reason", "NO_ONE_HOME"), key(),
				lateProvider, 409);
		String admin = "/api/v1/admin/visits/" + unreachable;
		Map<String, Object> pending = call(HttpMethod.GET, admin, ADMIN_VISIT, null, "ET", decider, 200);
		assertThat((List<Map<String, Object>>) pending.get("noAccessReports")).singleElement()
			.satisfies(entry -> assertThat(entry).containsEntry("decision", "PENDING"));
		call(HttpMethod.POST, admin + "/no-access-decision", ADMIN_VISIT + "/no-access-decision",
				body("lockVersion", pending.get("lockVersion"), "decision", "CONFIRM", "note", "Customer not home"), "ET",
				noDecide, 403);
		call(HttpMethod.POST, admin + "/no-access-decision", ADMIN_VISIT + "/no-access-decision",
				body("lockVersion", ((Number) pending.get("lockVersion")).longValue() + 1, "decision", "CONFIRM", "note",
						"Customer not home"),
				"ET", decider, 409);
		Map<String, Object> decided = call(HttpMethod.POST, admin + "/no-access-decision",
				ADMIN_VISIT + "/no-access-decision",
				body("lockVersion", pending.get("lockVersion"), "decision", "CONFIRM", "note", "Customer not home"), "ET",
				decider, 200);
		assertThat(decided).containsEntry("occurrenceStatus", "NO_ACCESS");
		call(HttpMethod.POST, admin + "/no-access-decision", ADMIN_VISIT + "/no-access-decision",
				body("lockVersion", decided.get("lockVersion"), "decision", "REJECT", "note", "Again"), "ET", decider, 409);
	}

	// ---- Helpers ----

	private String wrongFor(UUID occurrence, String customer) {
		IdentityApi.Answer shown = this.api.exchange(HttpMethod.GET, "/api/v1/visits/" + occurrence + "/check-in-code",
				null, null, customer);
		String right = (String) shown.json().get("code");
		return String.format("%04d", (Integer.parseInt(right) + 1) % 10_000);
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			@Nullable String marketOrKey, String token, int status) {
		boolean isKey = marketOrKey != null && !marketOrKey.equals("ET");
		IdentityApi.Answer answer = this.api.exchange(method, path, body, isKey ? null : marketOrKey, token,
				isKey ? Map.of("Idempotency-Key", marketOrKey) : Map.of());
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header))
			.as(header)
			.isNotNull());
		if (status == 200 && documented.headers().contains("Cache-Control")) {
			assertThat(answer.headers().getFirst("Cache-Control")).isEqualTo("no-store");
		}
		Object parsed = JsonMapper.shared().readValue(answer.body(), Object.class);
		assertThat(this.contract.violations(parsed, documented.schema(answer.contentType())))
			.as(method + " " + path + ": " + answer.body())
			.isEmpty();
		return answer.json();
	}

	private String accountToken(String phone, String accountType) {
		IdentityApi.Answer challenge = this.api.requestCode(phone, accountType);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-e1a");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn.string("accessToken");
	}

	private String staffToken(String... permissions) {
		UUID user = this.identity.staffUser("staff-e1a-" + UUID.randomUUID(), List.of("ET"), permissions);
		return this.identity.staffToken(user, this.clock.instant());
	}

	private static String phone() {
		return "+25190078" + String.format("%04d", PHONES.incrementAndGet() % 10_000);
	}

	private static String key() {
		return UUID.randomUUID().toString();
	}

	private static Map<String, Object> body(Object... pairs) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			body.put((String) pairs[i], pairs[i + 1]);
		}
		return body;
	}

}
