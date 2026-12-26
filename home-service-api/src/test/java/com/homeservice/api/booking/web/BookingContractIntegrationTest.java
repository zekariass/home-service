package com.homeservice.api.booking.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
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
import com.homeservice.api.booking.BookingTestAccess;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.pricing.PricingService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The booking endpoints answer as {@code contracts/openapi/modules/booking.yaml} says, through the
 * whole flow over HTTP: a customer's request, submitted, reviewed by staff, priced into an offer,
 * sent, and accepted (201, then 200 for the repeat). Every response has the documented status and
 * headers and a body that matches the documented schema (no missing and no undocumented fields),
 * problems included; and the documented examples of these operations match their schemas.
 */
@IntegrationTest
class BookingContractIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@Autowired
	PricingService pricing;

	@Autowired
	CurrencyDefinitions currencies;

	/** The application's own mapper, as the controllers write responses with it. */
	@Autowired
	JsonMapper mapper;

	private final OpenApiContract contract = OpenApiContract.load();

	IdentityTestData identity;

	IdentityApi api;

	BookingTestAccess.Service service;

	String customer;

	String staff;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.service = BookingTestAccess.publishService(this.context);
		this.api = new IdentityApi(this.port);
		this.customer = signIn("+251900000301");
		this.staff = this.identity.staffToken(this.identity.staffUser("test-booking-staff-" + UuidV7.next(),
				List.of("ET"), "booking.view-requests", "booking.manage-requests", "booking.manage-offers"), NOW);
	}

	@AfterEach
	void tearDown() {
		this.service.deleteCreated();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	void theWholeFlowAnswersAsTheContractSays() {
		Map<String, Object> created = call(HttpMethod.POST, "/api/v1/requests", "/api/v1/requests", requestInput(),
				null, this.customer, 201);
		String requestId = (String) created.get("id");
		String one = "/api/v1/requests/" + requestId;
		call(HttpMethod.GET, "/api/v1/requests", "/api/v1/requests", null, null, this.customer, 200);
		call(HttpMethod.GET, one, "/api/v1/requests/{requestId}", null, null, this.customer, 200);
		Map<String, Object> changed = call(HttpMethod.PATCH, one, "/api/v1/requests/{requestId}",
				body("lockVersion", created.get("lockVersion"), "customerNotes", "Fake note: ring twice"), null,
				this.customer, 200);
		Map<String, Object> submitted = call(HttpMethod.POST, one + "/submission",
				"/api/v1/requests/{requestId}/submission", body("lockVersion", changed.get("lockVersion")), null,
				this.customer, 200);
		assertThat(submitted.get("status")).isEqualTo("SUBMITTED");

		String admin = "/api/v1/admin/requests/" + requestId;
		call(HttpMethod.GET, "/api/v1/admin/requests", "/api/v1/admin/requests", null, "ET", this.staff, 200);
		call(HttpMethod.GET, admin, "/api/v1/admin/requests/{requestId}", null, "ET", this.staff, 200);
		Map<String, Object> reviewed = call(HttpMethod.POST, admin + "/review",
				"/api/v1/admin/requests/{requestId}/review", body("lockVersion", submitted.get("lockVersion")), "ET",
				this.staff, 200);
		assertThat(reviewed.get("status")).isEqualTo("UNDER_REVIEW");
		Map<String, Object> drafted = call(HttpMethod.POST, admin + "/offers",
				"/api/v1/admin/requests/{requestId}/offers", offerDraft(), "ET", this.staff, 201);
		String offerId = (String) drafted.get("id");
		Map<String, Object> sent = call(HttpMethod.POST, "/api/v1/admin/offers/" + offerId + "/sending",
				"/api/v1/admin/offers/{offerId}/sending",
				body("lockVersion", drafted.get("lockVersion"), "offerVersion", 1), "ET", this.staff, 200);
		call(HttpMethod.GET, admin + "/offers", "/api/v1/admin/requests/{requestId}/offers", null, "ET", this.staff,
				200);
		call(HttpMethod.GET, "/api/v1/admin/offers/" + offerId, "/api/v1/admin/offers/{offerId}", null, "ET",
				this.staff, 200);
		assertThat(sent.get("acceptableVersion")).isEqualTo(1);

		call(HttpMethod.GET, one + "/offers", "/api/v1/requests/{requestId}/offers", null, null, this.customer, 200);
		Map<String, Object> offer = call(HttpMethod.GET, "/api/v1/offers/" + offerId, "/api/v1/offers/{offerId}",
				null, null, this.customer, 200);
		assertThat(offer.get("acceptableVersion")).isEqualTo(1);
		Map<String, Object> accepted = call(HttpMethod.POST, "/api/v1/offers/" + offerId + "/acceptance",
				"/api/v1/offers/{offerId}/acceptance", body("offerVersion", 1), null, this.customer, 201);
		Map<String, Object> repeated = call(HttpMethod.POST, "/api/v1/offers/" + offerId + "/acceptance",
				"/api/v1/offers/{offerId}/acceptance", body("offerVersion", 1), null, this.customer, 200);
		assertThat(repeated).isEqualTo(accepted);
		assertThat(this.service.agreementsOf(UUID.fromString(offerId))).isEqualTo(1);
	}

	@Test
	void problemsAnswerAsTheContractSays() {
		Map<String, Object> created = call(HttpMethod.POST, "/api/v1/requests", "/api/v1/requests",
				body("serviceCode", this.service.code()), null, this.customer, 201);
		String one = "/api/v1/requests/" + created.get("id");

		Map<String, Object> incomplete = call(HttpMethod.POST, one + "/submission",
				"/api/v1/requests/{requestId}/submission", body("lockVersion", created.get("lockVersion")), null,
				this.customer, 422);
		assertThat(incomplete.get("errors")).asList().isNotEmpty();
		Map<String, Object> stale = call(HttpMethod.POST, one + "/submission",
				"/api/v1/requests/{requestId}/submission", body("lockVersion", 99), null, this.customer, 409);
		assertThat(stale.get("type")).isEqualTo("urn:home-service:problem:concurrent-change");
		Map<String, Object> notDraft = call(HttpMethod.POST, one + "/clarification-response",
				"/api/v1/requests/{requestId}/clarification-response",
				body("lockVersion", created.get("lockVersion"), "message", "Fake reply"), null, this.customer, 409);
		assertThat(notDraft.get("type")).isEqualTo("urn:home-service:problem:booking-state-conflict");
		call(HttpMethod.GET, "/api/v1/requests/" + UUID.randomUUID(), "/api/v1/requests/{requestId}", null, null,
				this.customer, 404);
		call(HttpMethod.GET, "/api/v1/requests", "/api/v1/requests", null, "ET", this.staff, 403);
		call(HttpMethod.GET, "/api/v1/admin/requests", "/api/v1/admin/requests", null, null, this.staff, 400);
		call(HttpMethod.GET, "/api/v1/admin/requests", "/api/v1/admin/requests", null, null, this.customer, 403);
		call(HttpMethod.GET, "/api/v1/admin/requests/" + created.get("id"), "/api/v1/admin/requests/{requestId}",
				null, "ET", this.identity.staffToken(this.identity.staffUser("test-booking-nobody-" + UuidV7.next(),
						List.of("ET"), "support.read-complaints"), NOW),
				403);
	}

	@Test
	@SuppressWarnings("unchecked")
	void safeguardingAnswersAsTheContractSays() {
		BookingTestAccess.Service guarded = BookingTestAccess.publishSafeguardedService(this.context);
		try {
			String requestId = submittedRequest(guarded.code(), BookingTestAccess.ANSWERS_WITH_HOUSEHOLD);
			String admin = "/api/v1/admin/requests/" + requestId;
			Map<String, Object> request = call(HttpMethod.GET, admin, "/api/v1/admin/requests/{requestId}", null, "ET",
					this.staff, 200);
			call(HttpMethod.POST, admin + "/review", "/api/v1/admin/requests/{requestId}/review",
					body("lockVersion", request.get("lockVersion")), "ET", this.staff, 200);
			String question = BookingTestAccess.PROTECTED_QUESTION;

			// Naming a protected answer without the permission: 403, and no offer.
			Map<String, Object> changing = offerDraft();
			changing.put("answerChanges", body("formVersion", 1, "set", body(question, 4)));
			call(HttpMethod.POST, admin + "/offers", "/api/v1/admin/requests/{requestId}/offers", changing, "ET",
					this.staff, 403);

			Map<String, Object> drafted = call(HttpMethod.POST, admin + "/offers",
					"/api/v1/admin/requests/{requestId}/offers", offerDraft(), "ET", this.staff, 201);
			Map<String, Object> withheld = firstVersion(drafted);
			Map<String, Object> form = (Map<String, Object>) withheld.get("form");
			assertThat((Map<String, Object>) form.get("answers")).doesNotContainKey(question).containsKey("bedrooms");
			assertThat(form.get("withheldQuestions")).isEqualTo(List.of(question));
			Map<String, Object> price = (Map<String, Object>) withheld.get("price");
			String offerId = (String) drafted.get("id");

			// Q21: a version priced from a protected answer shows staff without the permission only
			// each line's type, amount and whether it is informational. Pricing refuses a price book
			// that reads such an answer, so no flow reaches it: the mapping is checked on this
			// version's real snapshot, against the contract's schema.
			PriceSnapshotView snapshot = MarketScope.call(ETHIOPIA,
					() -> this.pricing.getSnapshot(UUID.fromString((String) price.get("snapshotId"))));
			Map<String, Object> mapped = this.mapper.convertValue(
					OfferResponses.AdminPrice.from(snapshot, true, OfferResponses.money(this.currencies)), Map.class);
			assertThat(this.contract.violations(mapped,
					this.contract.at("./modules/booking.yaml#/components/schemas/AdminOfferPrice"))).isEmpty();
			assertThat((List<Map<String, Object>>) mapped.get("lines")).isNotEmpty().allSatisfy(line -> {
				assertThat(line.keySet()).containsExactlyInAnyOrder("type", "amount", "informational", "withheld");
				assertThat(line.get("withheld")).isEqualTo(true);
			});
			assertThat(mapped.get("total")).isEqualTo(price.get("total"));
			assertThat(viewed(offerId)).isZero();

			String allowed = this.identity.staffToken(this.identity.staffUser("test-booking-guard-" + UuidV7.next(),
					List.of("ET"), "booking.view-requests", "booking.manage-offers",
					"booking.view-safeguarding-details"), NOW);
			Map<String, Object> shown = firstVersion(call(HttpMethod.GET, "/api/v1/admin/offers/" + offerId,
					"/api/v1/admin/offers/{offerId}", null, "ET", allowed, 200));
			Map<String, Object> full = (Map<String, Object>) shown.get("form");
			assertThat(((Map<String, Object>) full.get("answers")).get(question)).isEqualTo(3);
			assertThat(full).doesNotContainKey("withheldQuestions");
			assertThat((List<Map<String, Object>>) ((Map<String, Object>) shown.get("price")).get("lines"))
				.allSatisfy(line -> assertThat(line).containsKey("rule").doesNotContainKey("withheld"));
			assertThat(viewed(offerId)).isEqualTo(1);
		}
		finally {
			guarded.deleteCreated();
		}
	}

	@Test
	void anotherCustomersOfferIsNotFound() {
		String requestId = submittedRequest(this.service.code(), BookingTestAccess.ANSWERS);
		String admin = "/api/v1/admin/requests/" + requestId;
		Map<String, Object> request = call(HttpMethod.GET, admin, "/api/v1/admin/requests/{requestId}", null, "ET",
				this.staff, 200);
		call(HttpMethod.POST, admin + "/review", "/api/v1/admin/requests/{requestId}/review",
				body("lockVersion", request.get("lockVersion")), "ET", this.staff, 200);
		Map<String, Object> drafted = call(HttpMethod.POST, admin + "/offers",
				"/api/v1/admin/requests/{requestId}/offers", offerDraft(), "ET", this.staff, 201);
		String offerId = (String) drafted.get("id");
		call(HttpMethod.POST, "/api/v1/admin/offers/" + offerId + "/sending", "/api/v1/admin/offers/{offerId}/sending",
				body("lockVersion", drafted.get("lockVersion"), "offerVersion", 1), "ET", this.staff, 200);
		String stranger = signIn("+251900000303");

		call(HttpMethod.POST, "/api/v1/offers/" + offerId + "/acceptance", "/api/v1/offers/{offerId}/acceptance",
				body("offerVersion", 1), null, stranger, 404);
		call(HttpMethod.GET, "/api/v1/offers/" + offerId, "/api/v1/offers/{offerId}", null, null, stranger, 404);
		assertThat(this.service.agreementsOf(UUID.fromString(offerId))).isZero();
		call(HttpMethod.POST, "/api/v1/offers/" + offerId + "/acceptance", "/api/v1/offers/{offerId}/acceptance",
				body("offerVersion", 1), null, this.customer, 201);
	}

	@Test
	void theOnBehalfOperationsAnswerAsTheContractSays() {
		String requestId = submittedRequest(this.service.code(), BookingTestAccess.ANSWERS);
		String admin = "/api/v1/admin/requests/" + requestId;
		String path = "/api/v1/admin/requests/{requestId}";
		Map<String, Object> request = call(HttpMethod.GET, admin, path, null, "ET", this.staff, 200);
		Object lockVersion = request.get("lockVersion");

		// updateAdminRequest
		call(HttpMethod.PATCH, admin, path, body("lockVersion", lockVersion, "customerNotes", "Fake note"), "ET",
				this.staff, 400);
		String viewer = this.identity.staffToken(this.identity.staffUser("test-booking-viewer-" + UuidV7.next(),
				List.of("ET"), "booking.view-requests"), NOW);
		Map<String, Object> noted = body("lockVersion", lockVersion, "reason", "Customer called with a note",
				"customerNotes", "Fake note: ring twice", "recipient", null);
		call(HttpMethod.PATCH, admin, path, noted, "ET", viewer, 403);
		call(HttpMethod.PATCH, admin, path, noted, null, this.customer, 403);
		call(HttpMethod.PATCH, admin, path, noted, null, this.staff, 400);
		Map<String, Object> account = call(HttpMethod.PATCH, admin, path, body("lockVersion", lockVersion, "reason",
				"Fake reason", "recipient", body("type", "CUSTOMER", "customerId", UuidV7.next().toString())), "ET",
				this.staff, 422);
		assertThat(account.get("errors")).isEqualTo(List.of(body("pointer", "/recipient/type", "code", "not_supported")));
		Map<String, Object> changed = call(HttpMethod.PATCH, admin, path, noted, "ET", this.staff, 200);
		assertThat(changed.get("customerNotes")).isEqualTo("Fake note: ring twice");
		assertThat(changed).doesNotContainKey("recipient");
		assertThat(changed.get("status")).isEqualTo("SUBMITTED");
		call(HttpMethod.PATCH, admin, path, noted, "ET", this.staff, 409);
		call(HttpMethod.PATCH, "/api/v1/admin/requests/" + UUID.randomUUID(), path, noted, "ET", this.staff, 404);

		// submitRequestOnBehalf: the customer's own request is not staff's to submit.
		String submission = "/api/v1/admin/requests/{requestId}/submission";
		call(HttpMethod.POST, admin + "/submission", submission, body("lockVersion", changed.get("lockVersion")), "ET",
				this.staff, 409);
		UUID started = MarketScope.call(ETHIOPIA, () -> BookingTestAccess.staffStartedDraft(this.context,
				this.service.code(), UuidV7.next(), UuidV7.next(), true));
		Map<String, Object> draft = call(HttpMethod.GET, "/api/v1/admin/requests/" + started, path, null, "ET",
				this.staff, 200);
		assertThat(draft.get("source")).isEqualTo("PHONE");
		Map<String, Object> submitted = call(HttpMethod.POST, "/api/v1/admin/requests/" + started + "/submission",
				submission, body("lockVersion", draft.get("lockVersion")), "ET", this.staff, 200);
		assertThat(submitted.get("status")).isEqualTo("SUBMITTED");
		assertThat(submitted.get("createdByStaffId")).isNotNull();

		// withdrawRequestOnBehalf
		String withdrawal = "/api/v1/admin/requests/{requestId}/withdrawal";
		call(HttpMethod.POST, admin + "/withdrawal", withdrawal,
				body("lockVersion", changed.get("lockVersion"), "reason", "Fake\u0000reason"), "ET", this.staff, 400);
		call(HttpMethod.POST, admin + "/withdrawal", withdrawal,
				body("lockVersion", changed.get("lockVersion"), "reason", "Fake reason"), "ET", viewer, 403);
		Map<String, Object> withdrawn = call(HttpMethod.POST, admin + "/withdrawal", withdrawal,
				body("lockVersion", changed.get("lockVersion"), "reason", "The customer called: no longer needed"),
				"ET", this.staff, 200);
		assertThat(withdrawn.get("status")).isEqualTo("WITHDRAWN");
		call(HttpMethod.POST, admin + "/withdrawal", withdrawal,
				body("lockVersion", withdrawn.get("lockVersion"), "reason", "Fake reason"), "ET", this.staff, 409);
		call(HttpMethod.POST, "/api/v1/admin/requests/" + UUID.randomUUID() + "/withdrawal", withdrawal,
				body("lockVersion", 0, "reason", "Fake reason"), "ET", this.staff, 404);
		Map<String, Object> mine = call(HttpMethod.GET, "/api/v1/requests/" + requestId, "/api/v1/requests/{requestId}",
				null, null, this.customer, 200);
		assertThat(mine.get("status")).isEqualTo("WITHDRAWN");
	}

	@Test
	@SuppressWarnings("unchecked")
	void aStaffChangeOfSafeguardingAnswersAnswersAsTheContractSays() {
		BookingTestAccess.Service guarded = BookingTestAccess.publishSafeguardedService(this.context);
		try {
			String requestId = submittedRequest(guarded.code(), BookingTestAccess.ANSWERS_WITH_HOUSEHOLD);
			String admin = "/api/v1/admin/requests/" + requestId;
			String path = "/api/v1/admin/requests/{requestId}";
			Map<String, Object> request = call(HttpMethod.GET, admin, path, null, "ET", this.staff, 200);
			String question = BookingTestAccess.PROTECTED_QUESTION;

			Map<String, Object> refused = call(HttpMethod.PATCH, admin, path, body("lockVersion",
					request.get("lockVersion"), "reason", "Fake reason", "form",
					body("formVersion", 1, "set", body(question, 4))), "ET", this.staff, 403);
			Map<String, Object> removing = call(HttpMethod.PATCH, admin, path, body("lockVersion",
					request.get("lockVersion"), "reason", "Fake reason", "form",
					body("formVersion", 1, "remove", List.of(question))), "ET", this.staff, 403);
			assertThat(removing.get("detail")).isEqualTo(refused.get("detail"));

			Map<String, Object> changed = call(HttpMethod.PATCH, admin, path, body("lockVersion",
					request.get("lockVersion"), "reason", "Customer called about the bedrooms", "form",
					body("formVersion", 1, "set", body("bedrooms", 4))), "ET", this.staff, 200);
			Map<String, Object> form = (Map<String, Object>) changed.get("form");
			assertThat((Map<String, Object>) form.get("answers")).doesNotContainKey(question)
				.containsEntry("bedrooms", 4);
			assertThat(form.get("withheldQuestions")).isEqualTo(List.of(question));
		}
		finally {
			guarded.deleteCreated();
		}
	}

	@Test
	void everySafeguardingRefusalOfAStaffChangeIsTheSame403() {
		// household_size is protected; pet_details (protected) shows only if has_pets is true, and
		// hours shows only if duration (protected) is "hours".
		String[] marked = { "pet_details", "duration", BookingTestAccess.PROTECTED_QUESTION };
		BookingTestAccess.Service guarded = BookingTestAccess.publishServiceProtecting(this.context, marked);
		try {
			int second = guarded.publishFormVersion(marked);
			String requestId = submittedRequest(guarded.code(), BookingTestAccess.ANSWERS_WITH_HOUSEHOLD);
			String admin = "/api/v1/admin/requests/" + requestId;
			String path = "/api/v1/admin/requests/{requestId}";
			Object lockVersion = call(HttpMethod.GET, admin, path, null, "ET", this.staff, 200).get("lockVersion");
			List<Map<String, Object>> changes = List.of(
					body("formVersion", 1, "set", body(BookingTestAccess.PROTECTED_QUESTION, 4)),
					body("formVersion", 1, "remove", List.of(BookingTestAccess.PROTECTED_QUESTION)),
					body("formVersion", 1, "set", body("has_pets", true)),
					body("formVersion", 1, "set", body("hours", 5)),
					body("formVersion", second, "set", body("bedrooms", 3)));

			List<Map<String, Object>> refusals = new java.util.ArrayList<>();
			List<java.util.Set<String>> headers = new java.util.ArrayList<>();
			for (Map<String, Object> change : changes) {
				IdentityApi.Answer answer = this.api.exchange(HttpMethod.PATCH, admin,
						body("lockVersion", lockVersion, "reason", "Fake reason", "form", change), "ET", this.staff);
				assertThat(answer.status()).as(answer.body()).isEqualTo(403);
				Map<String, Object> problem = new LinkedHashMap<>(answer.json());
				problem.remove("correlationId");
				refusals.add(problem);
				headers.add(answer.headers().headerNames().stream().map(name -> name.toLowerCase(java.util.Locale.ROOT)).collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new)));
			}
			assertThat(refusals).allSatisfy(problem -> assertThat(problem).isEqualTo(refusals.get(0)));
			assertThat(headers).allSatisfy(names -> assertThat(names).isEqualTo(headers.get(0)));
			call(HttpMethod.PATCH, admin, path, body("lockVersion", lockVersion, "reason", "Fake reason", "form",
					body("formVersion", 1, "set", body(BookingTestAccess.PROTECTED_QUESTION, 4))), "ET", this.staff,
					403);
		}
		finally {
			guarded.deleteCreated();
		}
	}

	@Test
	void malformedChangesAndReasonsAnswerAsTheContractSays() {
		String requestId = submittedRequest(this.service.code(), BookingTestAccess.ANSWERS);
		String admin = "/api/v1/admin/requests/" + requestId;
		String path = "/api/v1/admin/requests/{requestId}";
		Object lockVersion = call(HttpMethod.GET, admin, path, null, "ET", this.staff, 200).get("lockVersion");
		java.util.List<Object> withNull = new java.util.ArrayList<>();
		withNull.add(null);

		call(HttpMethod.PATCH, admin, path, body("lockVersion", lockVersion, "reason", "Fake reason", "form",
				body("formVersion", 1, "set", body("bedrooms", 4), "remove", List.of("bedrooms"))), "ET", this.staff,
				400);
		call(HttpMethod.PATCH, admin, path, body("lockVersion", lockVersion, "reason", "Fake reason", "form",
				body("formVersion", 1, "remove", withNull)), "ET", this.staff, 400);
		Map<String, Object> blank = call(HttpMethod.PATCH, admin, path,
				body("lockVersion", lockVersion, "reason", "   ", "customerNotes", "Fake note"), "ET", this.staff, 422);
		assertThat(blank.get("errors")).isEqualTo(List.of(body("pointer", "/reason", "code", "invalid")));
		Map<String, Object> nul = call(HttpMethod.PATCH, admin, path, body("lockVersion", lockVersion, "reason",
				"Fake reason", "form", body("formVersion", 1, "set", body("access_notes", "Fake\u0000note"))), "ET",
				this.staff, 422);
		assertThat(nul.get("errors")).isEqualTo(List.of(body("pointer", "/form/set/access_notes", "code", "invalid")));
		call(HttpMethod.POST, admin + "/withdrawal", "/api/v1/admin/requests/{requestId}/withdrawal",
				body("lockVersion", lockVersion, "reason", "   "), "ET", this.staff, 400);
		Map<String, Object> input = requestInput();
		Map<String, String> values = new LinkedHashMap<>(BookingTestAccess.address());
		values.put("landmark", "Fake\u0000landmark");
		input.put("serviceAddress", body("values", values));
		Map<String, Object> created = call(HttpMethod.POST, "/api/v1/requests", "/api/v1/requests", input, null,
				this.customer, 422);
		assertThat(created.get("errors"))
			.isEqualTo(List.of(body("pointer", "/serviceAddress/values/landmark", "code", "invalid")));
	}

	@Test
	void theDocumentedExamplesMatchTheirSchemas() {
		for (String operation : this.contract.operations()) {
			if (!operation.contains("/api/v1/requests") && !operation.contains("/api/v1/offers")
					&& !operation.contains("/api/v1/admin/requests") && !operation.contains("/api/v1/admin/offers")) {
				continue;
			}
			String[] parts = operation.split(" ", 2);
			for (int status : List.of(200, 201)) {
				OpenApiContract.Response documented;
				try {
					documented = this.contract.response(parts[0], parts[1], status);
				}
				catch (RuntimeException absent) {
					continue;
				}
				for (String mediaType : documented.mediaTypes()) {
					Object example = documented.example(mediaType);
					if (example != null) {
						assertThat(this.contract.violations(example, documented.schema(mediaType)))
							.as(operation + " " + status + " example").isEmpty();
					}
				}
			}
		}
	}

	private Map<String, Object> call(HttpMethod method, String path, String contractPath, @Nullable Object body,
			@Nullable String market, String token, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, market, token);
		assertThat(answer.status()).as(method + " " + path + ": " + answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(answer.headers().getFirst(header))
			.as(header)
			.isNotNull());
		Object parsed = JsonMapper.shared().readValue(answer.body(), Object.class);
		assertThat(this.contract.violations(parsed, documented.schema(answer.contentType())))
			.as(method + " " + path + ": " + answer.body())
			.isEmpty();
		return answer.json();
	}

	/** A request for the service with these answers, created and submitted by the customer. */
	private String submittedRequest(String serviceCode, String answers) {
		Map<String, Object> created = call(HttpMethod.POST, "/api/v1/requests", "/api/v1/requests",
				requestInput(serviceCode, answers), null, this.customer, 201);
		String requestId = (String) created.get("id");
		call(HttpMethod.POST, "/api/v1/requests/" + requestId + "/submission", "/api/v1/requests/{requestId}/submission",
				body("lockVersion", created.get("lockVersion")), null, this.customer, 200);
		return requestId;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> firstVersion(Map<String, Object> offer) {
		return ((List<Map<String, Object>>) offer.get("versions")).stream()
			.filter(version -> Integer.valueOf(1).equals(version.get("version")))
			.findFirst()
			.orElseThrow();
	}

	private int viewed(String offerId) {
		return this.jdbc.sql("SELECT count(*) FROM audit_log WHERE action = :action AND target_id = :target")
			.param("action", BookingTestAccess.SAFEGUARDING_VIEWED)
			.param("target", offerId)
			.query(Integer.class)
			.single();
	}

	private Map<String, Object> requestInput() {
		return requestInput(this.service.code(), BookingTestAccess.ANSWERS);
	}

	private Map<String, Object> requestInput(String serviceCode, String answers) {
		Map<String, Object> input = new LinkedHashMap<>();
		input.put("serviceCode", serviceCode);
		input.put("model", "ONE_TIME_VISIT");
		input.put("form", body("formVersion", 1, "answers", JsonMapper.shared().readValue(answers, Map.class)));
		input.put("serviceAddress", body("values", BookingTestAccess.address()));
		input.put("preferredSchedule", schedule());
		input.put("recipient", body("type", "CONTACT", "name", "Test Recipient", "phoneNumber", "+251900000302"));
		return input;
	}

	private Map<String, Object> offerDraft() {
		Map<String, Object> draft = new LinkedHashMap<>();
		draft.put("variantCode", "regular");
		draft.put("agreementKind", "ONE_TIME_ORDER");
		draft.put("schedule", schedule());
		draft.put("conditions", List.of());
		draft.put("providerArrangement", body("kind", "TO_BE_ASSIGNED"));
		draft.put("messageToCustomer", "Fake message to the customer.");
		return draft;
	}

	private static Map<String, Object> schedule() {
		return body("type", "ONE_TIME", "date", LocalDate.of(2033, 5, 12).toString(), "startTime", "09:00",
				"durationMinutes", 240);
	}

	private static Map<String, Object> body(Object... keysAndValues) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < keysAndValues.length; i += 2) {
			body.put((String) keysAndValues[i], keysAndValues[i + 1]);
		}
		return body;
	}

	private String signIn(String phone) {
		IdentityApi.Answer challenge = this.api.requestCode(phone, "CUSTOMER");
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), code, "test-device-booking");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn.string("accessToken");
	}

}
