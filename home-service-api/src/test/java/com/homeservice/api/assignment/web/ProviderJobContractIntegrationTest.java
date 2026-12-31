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
import java.util.concurrent.atomic.AtomicInteger;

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
 * The provider app's job offers and jobs (P1.C1b-2) and staff's replacement answer as
 * {@code contracts/openapi/modules/assignment.yaml} says, over HTTP: statuses, the
 * {@code Cache-Control: no-store} header, bodies with no missing and no undocumented fields, and
 * the problems, provider tokens only.
 */
@IntegrationTest
class ProviderJobContractIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. The visit is the next day, 10:00 to 12:00. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final String OFFERS = "/api/v1/provider/job-offers";

	static final String OFFER = OFFERS + "/{assignmentId}";

	static final String JOBS = "/api/v1/provider/jobs";

	static final String JOB = JOBS + "/{assignmentId}";

	static final String CREATE = "/api/v1/admin/occurrence-staffing/{occurrenceId}/assignments";

	static final String REPLACEMENT = "/api/v1/admin/assignments/{assignmentId}/replacement";

	private static final AtomicInteger PHONES = new AtomicInteger();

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

	String staff;

	UUID occurrence;

	UUID provider;

	String phone;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new IdentityApi(this.port);
		this.data = new AssignmentTestAccess(this.context);
		this.data.ensurePayBook(NOW);
		this.staff = this.identity.staffToken(this.identity.staffUser("test-provider-jobs-" + UuidV7.next(),
				List.of("ET"), "assignment.manage-assignments", "assignment.view-assignments",
				"assignment.search-candidates", "assignment.view-provider-pay"), NOW);
		this.occurrence = this.data.occurrence(LocalDate.of(2033, 5, 3), LocalTime.of(10, 0), Duration.ofHours(2));
		this.provider = this.data.cleanerForOccurrences("Abebe", 0, NOW);
		this.phone = fakePhone();
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void theOffersAndJobsAnswerAsTheContractSays() {
		this.occurrence = this.data.occurrence(LocalDate.of(2033, 5, 3), LocalTime.of(14, 0), Duration.ofHours(2),
				"Example");
		String token = providerToken(this.provider, this.phone);
		String id = (String) create(body("lockVersion", 0, "slotId", this.occurrence, "providerId", this.provider,
				"mode", "OFFER")).get("id");

		Map<String, Object> list = call(HttpMethod.GET, OFFERS, OFFERS, null, token, 200, Map.of());
		assertThat((List<Map<String, Object>>) list.get("items")).singleElement()
			.satisfies(offer -> assertThat(offer).containsEntry("assignmentId", id)
				.containsEntry("status", "OPEN")
				.doesNotContainKeys("serviceAddress", "location", "customerFirstName"));
		call(HttpMethod.GET, OFFERS + "/" + id, OFFER, null, token, 200, Map.of());

		Map<String, Object> job = call(HttpMethod.POST, OFFERS + "/" + id + "/acceptance", OFFER + "/acceptance",
				body("recordedAt", NOW.toString()), token, 200, key());
		assertThat(job).containsEntry("detailsStatus", "NOT_YET_RELEASED").doesNotContainKey("details");
		assertThat(job.get("allowedActions")).isEqualTo(List.of("WITHDRAW"));
		Map<String, Object> accepted = call(HttpMethod.GET, OFFERS + "/" + id, OFFER, null, token, 200, Map.of());
		assertThat(accepted).containsEntry("status", "ACCEPTED").containsKey("decidedAt").doesNotContainKey("respondBy");

		// The details are released 24 hours before the start (ILLUSTRATIVE).
		this.clock.fixAt(STARTS.plus(Duration.ofHours(2)));
		String later = signIn(this.phone);
		Map<String, Object> released = call(HttpMethod.GET, JOBS + "/" + id, JOB, null, later, 200, Map.of());
		assertThat(released).containsEntry("detailsStatus", "RELEASED");
		assertThat((Map<String, Object>) released.get("details")).containsKeys("serviceAddress", "location", "team")
			.containsEntry("customerFirstName", "Example")
			.doesNotContainKey("customerNotes");
		Map<String, Object> jobs = call(HttpMethod.GET, JOBS + "?from=2033-05-03&to=2033-05-03", JOBS, null, later, 200,
				Map.of());
		assertThat((List<?>) jobs.get("items")).hasSize(1);

		call(HttpMethod.POST, JOBS + "/" + id + "/withdrawal", JOB + "/withdrawal",
				body("reasonCode", "UNABLE_TO_ATTEND"), later, 204, key());
		call(HttpMethod.GET, JOBS + "/" + id, JOB, null, later, 404, Map.of());
	}

	@Test
	void problemsAnswerAsTheContractSays() {
		String token = providerToken(this.provider, this.phone);
		String id = (String) create(body("lockVersion", 0, "slotId", this.occurrence, "providerId", this.provider,
				"mode", "OFFER")).get("id");
		String acceptance = OFFERS + "/" + id + "/acceptance";

		// Providers only.
		String customer = signIn(fakePhone(), "CUSTOMER");
		call(HttpMethod.GET, OFFERS, OFFERS, null, customer, 403, Map.of());
		call(HttpMethod.GET, JOBS, JOBS, null, this.staff, 403, Map.of());
		call(HttpMethod.GET, OFFERS, OFFERS, null, null, 401, Map.of());

		// Another provider never sees the offer.
		UUID other = this.data.cleanerForOccurrences("Other", 300, NOW);
		String otherToken = providerToken(other, fakePhone());
		call(HttpMethod.GET, OFFERS + "/" + id, OFFER, null, otherToken, 404, Map.of());
		call(HttpMethod.POST, acceptance, OFFER + "/acceptance", body(), otherToken, 404, key());

		// The key is required, and a field the body's schema does not have is refused.
		IdentityApi.Answer withoutKey = this.api.exchange(HttpMethod.POST, acceptance, body(), "ET", token);
		assertThat(withoutKey.status()).isEqualTo(400);
		call(HttpMethod.POST, acceptance, OFFER + "/acceptance", body("extra", 1), token, 400, key());
		Map<String, Object> future = call(HttpMethod.POST, acceptance, OFFER + "/acceptance",
				body("recordedAt", NOW.plus(Duration.ofMinutes(3)).toString()), token, 422, key());
		assertThat(future.get("errors")).isEqualTo(List.of(body("pointer", "/recordedAt", "code", "in_future")));
		call(HttpMethod.GET, JOBS + "?from=2033-05-03&to=2033-05-02", JOBS, null, token, 400, Map.of());

		// Once accepted, the offer can no longer be declined.
		call(HttpMethod.POST, acceptance, OFFER + "/acceptance", body(), token, 200, key());
		Map<String, Object> unavailable = call(HttpMethod.POST, OFFERS + "/" + id + "/decline", OFFER + "/decline",
				body("reasonCode", "NOT_AVAILABLE"), token, 409, key());
		assertThat(unavailable).containsEntry("type", "urn:home-service:problem:job-offer-unavailable");

		// Too late to withdraw in the app once the visit has started.
		this.clock.fixAt(STARTS.plusSeconds(60));
		String later = signIn(this.phone);
		Map<String, Object> late = call(HttpMethod.POST, JOBS + "/" + id + "/withdrawal", JOB + "/withdrawal",
				body("reasonCode", "TRANSPORT"), later, 409, key());
		assertThat(late).containsEntry("type", "urn:home-service:problem:assignment-state-conflict");
		call(HttpMethod.POST, JOBS + "/" + id + "/withdrawal", JOB + "/withdrawal", body(), later, 400, key());
	}

	@Test
	void aReplacementAnswersAsTheContractSays() {
		Map<String, Object> accepted = create(body("lockVersion", 0, "slotId", this.occurrence, "providerId",
				this.provider, "mode", "RECORD_ACCEPTANCE", "response",
				body("channel", "PHONE", "respondedAt", NOW.toString())));
		String id = (String) accepted.get("id");
		Object version = accepted.get("lockVersion");
		UUID other = this.data.cleanerForOccurrences("Other", 300, NOW);
		String path = "/api/v1/admin/assignments/" + id + "/replacement";

		Map<String, Object> replacement = call(HttpMethod.POST, path, REPLACEMENT,
				body("lockVersion", version, "providerId", other, "mode", "OFFER"), this.staff, 201, key());

		assertThat(replacement).containsEntry("replacesAssignmentId", id).containsEntry("status", "AWAITING_RESPONSE");
		IdentityApi.Answer withoutKey = this.api.exchange(HttpMethod.POST, path,
				body("lockVersion", version, "providerId", other, "mode", "OFFER"), "ET", this.staff);
		assertThat(withoutKey.status()).isEqualTo(400);
		call(HttpMethod.POST, path, REPLACEMENT,
				body("lockVersion", version, "providerId", other, "mode", "IDENTIFY_CANDIDATE", "alsoSms", true), this.staff,
				400, key());
		call(HttpMethod.POST, path, REPLACEMENT,
				body("lockVersion", version, "providerId", other, "mode", "OFFER", "slotId", this.occurrence), this.staff, 400,
				key());
		call(HttpMethod.POST, "/api/v1/admin/assignments/" + UuidV7.next() + "/replacement", REPLACEMENT,
				body("lockVersion", 0, "providerId", other, "mode", "OFFER"), this.staff, 404, key());
		Map<String, Object> pending = call(HttpMethod.POST, path, REPLACEMENT,
				body("lockVersion", version, "providerId", this.data.cleanerForOccurrences("Third", 600, NOW), "mode", "OFFER"),
				this.staff, 409, key());
		assertThat(pending).containsEntry("type", "urn:home-service:problem:assignment-state-conflict");
	}

	// ---- Helpers ----

	private Map<String, Object> create(Map<String, Object> body) {
		return call(HttpMethod.POST, "/api/v1/admin/occurrence-staffing/" + this.occurrence + "/assignments", CREATE,
				body, this.staff, 201, key());
	}

	/** Signs in a provider account with a fake phone number and links it to the provider record. */
	private String providerToken(UUID providerId, String phoneNumber) {
		String token = signIn(phoneNumber);
		this.jdbc.sql("UPDATE providers SET account_id = :account WHERE id = :id")
			.param("account", UUID.fromString((String) this.api.me(token).json().get("id")))
			.param("id", providerId)
			.update();
		return token;
	}

	private String signIn(String phoneNumber) {
		return signIn(phoneNumber, "PROVIDER");
	}

	private String signIn(String phoneNumber, String accountType) {
		IdentityApi.Answer challenge = this.api.requestCode(phoneNumber, accountType);
		assertThat(challenge.status()).as(challenge.body()).isLessThan(300);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-jobs");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn.string("accessToken");
	}

	/** A fake Ethiopian mobile number, never a real person's. */
	private static String fakePhone() {
		return "+25190066" + String.format("%04d", PHONES.incrementAndGet() % 10_000);
	}

	private static Map<String, String> key() {
		return Map.of("Idempotency-Key", "test-key-" + UuidV7.next());
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			@Nullable String token, int status, Map<String, String> headers) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, "ET", token, headers);
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header))
			.as(header)
			.isNotNull());
		if (status == 200 || status == 201) {
			assertThat(answer.headers().getFirst("Cache-Control")).isEqualTo("no-store");
		}
		if (status == 204) {
			assertThat(answer.body()).isEmpty();
			return Map.of();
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
