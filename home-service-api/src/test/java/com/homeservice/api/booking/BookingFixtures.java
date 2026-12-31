package com.homeservice.api.booking;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.CatalogueText;
import com.homeservice.api.catalogue.NewService;
import com.homeservice.api.catalogue.NewVariant;
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.pricing.PriceBookVersionView;
import com.homeservice.api.pricing.PriceTestRun;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.pricing.PriceCondition;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A priced test service in Ethiopia, available in the seeded Bole zone, with the illustrative
 * house-cleaning form, and the steps of the booking flow on it; and the clean-up AGENTS.md
 * section 6 asks for.
 * <p>
 * <b>Every price here is illustrative</b> (Design §5.2), chosen to exercise the rules; names,
 * phone numbers and addresses are fake.
 */
final class BookingFixtures {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID ADDIS_ABABA = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	static final UUID ADDIS_KETEMA = UUID.fromString("01a2a7ec-2200-70a8-bdd4-6dcf82d62d5b");

	static final UUID BOLE_ZONE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("test-booking-maker"), "admin-console");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("test-booking-checker"), "admin-console");

	static final List<CatalogueText> TEXTS = List.of(new CatalogueText("en", "Test entry", "Fake test data.", false),
			new CatalogueText("am", "Test entry", "Fake test data.", true));

	/** An illustrative price book: visit 300, ETB 150 per bedroom, ETB 90 per hour, a minimum of ETB 600. */
	static final String PRICE_BOOK = """
			{"currency": "ETB", "variants": ["regular", "deep"],
			 "dimensions": {"bedrooms": "COUNT", "hours": "COUNT", "extras": "CODES", "has_pets": "FLAG"},
			 "rules": [
			   {"type": "BASE", "code": "visit", "labels": {"en": "Illustrative visit"}, "amount": "300.00"},
			   {"type": "BASE", "code": "deep", "labels": {"en": "Illustrative deep"}, "amount": "250.00",
			    "when": {"variants": ["deep"]}},
			   {"type": "PER_UNIT", "code": "bedrooms", "labels": {"en": "Illustrative bedrooms"},
			    "dimension": "bedrooms", "rate": "150.00"},
			   {"type": "PER_UNIT", "code": "hours", "labels": {"en": "Illustrative hours"},
			    "dimension": "hours", "rate": "90.00"},
			   {"type": "MINIMUM", "code": "minimum", "labels": {"en": "Illustrative minimum"}, "amount": "600.00"},
			   {"type": "ROUNDING", "code": "rounding", "labels": {"en": "Illustrative rounding"},
			    "increment": "1", "mode": "HALF_UP", "lineMode": "HALF_UP"}],
			 "testCases": [{"name": "three-bedrooms-four-hours", "input": {"variant": "regular",
			   "dimensions": {"bedrooms": 3, "hours": 4}}, "expected": {"total": "1110.00"}}]}
			""";

	/** Answers to the illustrative house-cleaning form: a villa, 3 bedrooms, 4 hours. */
	static final String ANSWERS = "{\"property_type\": \"villa\", \"bedrooms\": 3, \"bathrooms\": 2, "
			+ "\"has_pets\": false, \"duration\": \"hours\", \"hours\": 4, \"extras\": [\"laundry\"], "
			+ "\"materials\": \"provider\"}";

	/** {@link #ANSWERS} with a household of 3, the answer the safeguarded form protects. */
	static final String ANSWERS_WITH_HOUSEHOLD = ANSWERS.replace("\"bathrooms\": 2, ",
			"\"bathrooms\": 2, \"household_size\": 3, ");

	/** The protected question of the safeguarded form. */
	static final String PROTECTED_QUESTION = "household_size";

	final String serviceCode = "test-booking-" + Long.toString(System.nanoTime(), 36);

	/** A fake customer account. */
	final UUID customerId = UuidV7.next();

	/** Staff without {@code booking.view-safeguarding-details}. */
	final StaffAccess staff = new StaffAccess(UuidV7.next(), false);

	/** Staff with {@code booking.view-safeguarding-details}. */
	final StaffAccess safeguardingStaff = new StaffAccess(UuidV7.next(), true);

	private final CatalogueAdministration catalogue;

	private final ServiceForms forms;

	private final PricingAdministration pricing;

	private final RequestService requests;

	private final OfferService offers;

	private final JdbcClient jdbc;

	private final Clock clock;

	BookingFixtures(CatalogueAdministration catalogue, ServiceForms forms, PricingAdministration pricing,
			RequestService requests, OfferService offers, JdbcClient jdbc, Clock clock) {
		this.catalogue = catalogue;
		this.forms = forms;
		this.pricing = pricing;
		this.requests = requests;
		this.offers = offers;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Creates the service, its variants, form and price book, available in Bole. */
	BookingFixtures publishService() {
		return publishService(seedForm(), PRICE_BOOK);
	}

	/**
	 * As {@link #publishService()}, with the form's {@code household_size} question marked
	 * {@code child_or_elderly}. The price book does not read it: pricing refuses a price book that
	 * reads a dimension such a question sets (PriceBookFormCheck).
	 */
	BookingFixtures publishSafeguardedService() {
		return publishService(safeguardedForm(), PRICE_BOOK);
	}

	/** As {@link #publishService()}, with this form (for example {@link #formProtecting}). */
	BookingFixtures publishService(JsonNode form) {
		return publishService(form, PRICE_BOOK);
	}

	private BookingFixtures publishService(JsonNode form, String priceBook) {
		inEthiopia(() -> this.catalogue.createService(new NewService(this.serviceCode, "cleaning", "standard",
				Set.of(ServiceModel.ONE_TIME_VISIT), 99, true, TEXTS), MAKER.actor()));
		inEthiopia(() -> this.catalogue.addVariant(this.serviceCode, new NewVariant("regular", 1, TEXTS)));
		inEthiopia(() -> this.catalogue.addVariant(this.serviceCode, new NewVariant("deep", 2, TEXTS)));
		inEthiopia(() -> this.catalogue.setAvailableZones(this.serviceCode, Set.of(BOLE_ZONE)));
		inEthiopia(() -> {
			ServiceFormView draft = this.forms.createDraft(this.serviceCode, form, "Test form", MAKER);
			return this.forms.publish(this.serviceCode, draft.versionId(), null, MAKER);
		});
		inEthiopia(() -> {
			PriceBookVersionView draft = this.pricing.createDraft(this.serviceCode, json(priceBook), "Illustrative",
					MAKER);
			this.pricing.submitForApproval(this.serviceCode, draft.versionId(), null, MAKER);
			PriceTestRun reviewed = this.pricing.runTestCases(this.serviceCode, draft.versionId());
			return this.pricing.approve(this.serviceCode, draft.versionId(), reviewed.fingerprint(), CHECKER);
		});
		return this;
	}

	/** A fake address in Bole, Addis Ababa. */
	static Map<String, String> address() {
		Map<String, String> address = new LinkedHashMap<>();
		address.put("location", "8.9950,38.8000");
		address.put("city", ADDIS_ABABA.toString());
		address.put("sub_city", ADDIS_KETEMA.toString());
		address.put("woreda", "Test woreda 01");
		address.put("landmark", "Test landmark");
		return address;
	}

	/** A one-time visit ten days from the clock's date, at 09:00 for four hours. */
	ScheduleRule visit() {
		return new ScheduleRule.OneTime(LocalDate.ofInstant(this.clock.instant(), BOLE_TIME).plusDays(10),
				LocalTime.of(9, 0), Duration.ofHours(4));
	}

	static final java.time.ZoneId BOLE_TIME = java.time.ZoneId.of("Africa/Addis_Ababa");

	/** A complete request details for the customer. */
	RequestDetails details() {
		return details(ANSWERS);
	}

	/** A complete request details for the customer, with these answers. */
	RequestDetails details(String answers) {
		return new RequestDetails(null, ServiceModel.ONE_TIME_VISIT, new AnswersInput(1, (ObjectNode) json(answers)),
				address(), visit(), null, null);
	}

	/** A request the customer submitted and staff started to review. */
	RequestView requestUnderReview() {
		return requestUnderReview(ANSWERS);
	}

	/** A request with these answers, submitted by the customer and under review. */
	RequestView requestUnderReview(String answers) {
		return inEthiopia(() -> {
			RequestView draft = this.requests.create(this.customerId, this.serviceCode, details(answers));
			RequestView submitted = this.requests.submit(this.customerId, draft.id(), draft.lockVersion());
			return this.requests.startReview(this.staff, submitted.id(), submitted.lockVersion());
		});
	}

	/** The operator's choices for a regular one-time visit. */
	OfferDraft draft() {
		return new OfferDraft("regular", AgreementKind.ONE_TIME_ORDER, visit(), null, Set.<PriceCondition>of(),
				ProviderArrangement.TO_BE_ASSIGNED, "Fake message to the customer.");
	}

	/** An offer with version 1 sent to the customer. */
	OfferView sentOffer() {
		RequestView request = requestUnderReview();
		return inEthiopia(() -> {
			OfferView offer = this.offers.create(this.staff, request.id(), draft());
			return this.offers.send(this.staff, offer.id(), offer.lockVersion(), 1);
		});
	}

	/** Revises the offer from its SENT version and sends the revision. */
	OfferView reviseAndSend(OfferView offer) {
		return inEthiopia(() -> {
			OfferView revised = this.offers.revise(this.staff, offer.id(), offer.lockVersion(), null);
			return this.offers.send(this.staff, offer.id(), revised.lockVersion(), revised.draftVersion().orElseThrow());
		});
	}

	/** Agreement IDs created for this service's offers. */
	List<UUID> agreementIds() {
		return this.jdbc.sql("""
				SELECT v.agreement_id FROM offer_versions v
				WHERE v.service_code = :service AND v.agreement_id IS NOT NULL
				""").param("service", this.serviceCode).query(UUID.class).list();
	}

	/** Invoices of this service's agreements, counted across the market. */
	int invoicesOf(UUID offerId) {
		return this.jdbc.sql("""
				SELECT count(*) FROM invoices
				WHERE agreement_id IN (SELECT id FROM agreements WHERE offer_id = :offer)
				""").param("offer", offerId).query(Integer.class).single();
	}

	/** Agreements of an offer, counted in the database (whatever the service says). */
	int agreementsOf(UUID offerId) {
		return this.jdbc.sql("SELECT count(*) FROM agreements WHERE offer_id = :offer")
			.param("offer", offerId)
			.query(Integer.class)
			.single();
	}

	/** Deletes what the test created, once the listeners about it have finished. */
	void deleteCreated() {
		List<UUID> agreements = agreementIds();
		ListenerCompletion.awaitFinished(this.jdbc, Duration.ofSeconds(30), () -> agreements, () -> true);
		for (UUID agreementId : agreements) {
			Map<String, Object> ids = Map.of("agreement", agreementId);
			this.jdbc.sql("""
					DELETE FROM shared_timer WHERE target_id = :agreement
					   OR target_id IN (SELECT id FROM billing_schedules WHERE agreement_id = :agreement)
					   OR target_id IN (SELECT id FROM invoices WHERE agreement_id = :agreement)
					""").params(ids).update();
			this.jdbc.sql("UPDATE billing_schedules SET next_issue_at = NULL, ended_at = :now "
					+ "WHERE agreement_id = :agreement AND ended_at IS NULL")
				.params(ids)
				.param("now", Timestamp.from(this.clock.instant()))
				.update();
			this.jdbc.sql("DELETE FROM occurrences WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM schedules WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM agreements WHERE id = :agreement").params(ids).update();
		}
		Map<String, Object> service = Map.of("service", this.serviceCode);
		this.jdbc.sql("""
				DELETE FROM shared_timer WHERE target_id IN
				  (SELECT id FROM offer_versions WHERE service_code = :service)
				""").params(service).update();
		this.jdbc.sql("DELETE FROM offer_versions WHERE service_code = :service").params(service).update();
		this.jdbc.sql("""
				DELETE FROM offers WHERE request_id IN (SELECT id FROM service_requests WHERE service_code = :service)
				""").params(service).update();
		this.jdbc.sql("""
				DELETE FROM request_staff_notes WHERE request_id IN
				  (SELECT id FROM service_requests WHERE service_code = :service)
				""").params(service).update();
		this.jdbc.sql("DELETE FROM service_requests WHERE service_code = :service").params(service).update();
		this.jdbc.sql("DELETE FROM services WHERE code = :service").params(service).update();
	}

	/** Publishes another version of the service's form; returns its number. */
	int publishFormVersion(JsonNode form) {
		return inEthiopia(() -> {
			ServiceFormView draft = this.forms.createDraft(this.serviceCode, form, "Test form", MAKER);
			return this.forms.publish(this.serviceCode, draft.versionId(), null, MAKER);
		}).number();
	}

	static JsonNode json(String text) {
		return ConfigContent.parse(text).tree();
	}

	/** The seed form with {@code household_size} marked {@code child_or_elderly}. */
	static JsonNode safeguardedForm() {
		return formProtecting(PROTECTED_QUESTION);
	}

	/** The seed form with these questions marked {@code child_or_elderly}. */
	static JsonNode formProtecting(String... questions) {
		Set<String> marked = Set.of(questions);
		JsonNode form = seedForm();
		for (JsonNode question : form.get("questions")) {
			if (marked.contains(question.get("id").asString())) {
				((ObjectNode) question).put("sensitivity", "child_or_elderly");
			}
		}
		return form;
	}

	static JsonNode seedForm() {
		try (InputStream input = BookingFixtures.class
			.getResourceAsStream("/catalogue/illustrative-forms/ET/house-cleaning.json")) {
			return new tools.jackson.databind.json.JsonMapper().readTree(input);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

}
