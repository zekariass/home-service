package com.homeservice.api.phase0;

import static com.homeservice.api.phase0.Phase0Fixtures.CHECKER;
import static com.homeservice.api.phase0.Phase0Fixtures.ETHIOPIA;
import static com.homeservice.api.phase0.Phase0Fixtures.MAKER;
import static com.homeservice.api.phase0.Phase0Fixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.catalogue.AnsweredForm;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.CatalogueText;
import com.homeservice.api.catalogue.NewService;
import com.homeservice.api.catalogue.NewVariant;
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.pricing.PriceBookVersionView;
import com.homeservice.api.pricing.PriceQuote;
import com.homeservice.api.pricing.PriceRequest;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.pricing.PriceTestCaseResult.Outcome;
import com.homeservice.api.pricing.PriceTestCaseResult;
import com.homeservice.api.pricing.PriceTestCasesFailedException;
import com.homeservice.api.pricing.PriceTestRun;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.pricing.PricingService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 0 exit criterion 3 (Plan §4), its backend half: "An operator can sign in to Admin, edit and
 * publish a versioned cleaning service with a form and a price, and see the price test cases pass."
 * <p>
 * Through the published catalogue, pricing and configuration-versioning services an operator
 * creates a cleaning service in the seeded Ethiopia market, publishes its customer form, writes
 * its price book with price test cases, sees the test cases pass with each case's expected and
 * computed price, and publishes it through maker-checker approval (Design §5.6, §9.2). The
 * versions are kept, audited and priced from: a quote and its snapshot name the version, and
 * the next version shows the checker every price the published version's test cases cover that
 * it changes.
 * <p>
 * Not covered here, and why: signing in to Admin waits for decision D5 (the identity provider),
 * and the Admin screen waits for its staff API contract (P0.29b) and the screen itself (P0.29c).
 * The service record itself is not versioned (Design §5.6 versions its form and its price book,
 * which are what this test publishes). Every price is <b>illustrative</b> (Design §5.2).
 */
@IntegrationTest
class CleaningServicePublishingExitCriterionIntegrationTest {

	static final Instant NOW = Instant.parse("2033-06-06T06:00:00Z");

	static final List<CatalogueText> TEXTS = List.of(
			new CatalogueText("en", "Test cleaning", "Fake test data.", false),
			new CatalogueText("am", "የሙከራ ጽዳት", "የሙከራ መረጃ።", true));

	/** Answers to the illustrative house-cleaning form: a villa, 3 bedrooms, 4 hours, laundry. */
	static final String ANSWERS = "{\"property_type\": \"villa\", \"bedrooms\": 3, \"bathrooms\": 2, "
			+ "\"has_pets\": false, \"duration\": \"hours\", \"hours\": 4, \"extras\": [\"laundry\"], "
			+ "\"materials\": \"provider\"}";

	@Autowired
	CatalogueAdministration catalogue;

	@Autowired
	ServiceForms forms;

	@Autowired
	PricingAdministration pricingAdministration;

	@Autowired
	PricingService pricing;

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	/**
	 * Configuration versions are kept for good, so every test uses its own service code: the
	 * random end of a fresh UUIDv7.
	 */
	final String serviceCode = "test-phase0-cleaning-" + UuidV7.next().toString().substring(24);

	@BeforeEach
	void fixTime() {
		this.clock.fixAt(NOW);
	}

	@AfterEach
	void cleanUp() {
		// The configuration versions, snapshots and audit entries stay; the service code is unique.
		this.jdbc.sql("DELETE FROM services WHERE code = ?").param(this.serviceCode).update();
		this.clock.useSystemTime();
	}

	/**
	 * An illustrative price book for the house-cleaning form: a visit, a rate per bedroom and per
	 * hour, laundry, a minimum, rounding to 1 ETB and 15% tax added, with three price test cases.
	 */
	static String priceBook(String visit, String bigHomeTotal, String smallHomeTotal, String minimumTotal) {
		return """
				{"currency": "ETB", "variants": ["regular", "deep"],
				 "dimensions": {"bedrooms": "COUNT", "hours": "COUNT", "extras": "CODES"},
				 "rules": [
				   {"type": "BASE", "code": "visit", "labels": {"en": "Illustrative visit"}, "amount": "%s"},
				   {"type": "BASE", "code": "laundry", "labels": {"en": "Illustrative laundry"}, "amount": "120.00",
				    "when": {"dimensions": [{"dimension": "extras", "includes": "laundry"}]}},
				   {"type": "PER_UNIT", "code": "bedrooms", "labels": {"en": "Illustrative bedrooms"},
				    "dimension": "bedrooms", "rate": "150.00"},
				   {"type": "PER_UNIT", "code": "hours", "labels": {"en": "Illustrative hours"},
				    "dimension": "hours", "rate": "90.00"},
				   {"type": "MINIMUM", "code": "minimum", "labels": {"en": "Illustrative minimum"}, "amount": "600.00"},
				   {"type": "ROUNDING", "code": "rounding", "labels": {"en": "Illustrative rounding"},
				    "increment": "1", "mode": "HALF_UP", "lineMode": "HALF_UP"},
				   {"type": "TAX", "code": "vat", "labels": {"en": "Illustrative tax"},
				    "rate": "15", "inclusive": false, "mode": "HALF_UP"}],
				 "testCases": [
				   {"name": "three-bedrooms-four-hours-laundry",
				    "input": {"variant": "regular", "dimensions": {"bedrooms": 3, "hours": 4, "extras": ["laundry"]}},
				    "expected": {"total": "%s"}},
				   {"name": "one-bedroom-two-hours",
				    "input": {"variant": "regular", "dimensions": {"bedrooms": 1, "hours": 2}},
				    "expected": {"total": "%s"}},
				   {"name": "minimum-charge",
				    "input": {"variant": "regular", "dimensions": {"bedrooms": 1, "hours": 1}},
				    "expected": {"total": "%s"}}]}
				""".formatted(visit, bigHomeTotal, smallHomeTotal, minimumTotal);
	}

	@Test
	void anOperatorPublishesAVersionedCleaningServiceWithAFormAndAPriceWhoseTestCasesPass() {
		// The service, in the seeded cleaning category.
		ServiceView service = inEthiopia(() -> {
			this.catalogue.createService(new NewService(this.serviceCode, "cleaning", "standard",
					Set.of(ServiceModel.ONE_TIME_VISIT, ServiceModel.RECURRING_PLAN), 99, true, TEXTS), MAKER.actor());
			this.catalogue.addVariant(this.serviceCode, new NewVariant("regular", 1, TEXTS));
			this.catalogue.addVariant(this.serviceCode, new NewVariant("deep", 2, TEXTS));
			return this.catalogue.getService(this.serviceCode);
		});
		assertThat(service.categoryCode()).isEqualTo("cleaning");

		// Its form, version 1.
		ServiceFormView form = inEthiopia(() -> {
			ServiceFormView draft = this.forms.createDraft(this.serviceCode, houseCleaningForm(), "First form", MAKER);
			return this.forms.publish(this.serviceCode, draft.versionId(), null, MAKER);
		});
		assertThat(form.number()).isEqualTo(1);
		assertThat(form.status()).isEqualTo(Status.PUBLISHED);
		assertThat(inEthiopia(() -> this.forms.findFormInEffect(this.serviceCode))).map(ServiceFormView::versionId)
			.contains(form.versionId());

		// Its price book, version 1: the maker drafts it and runs its price test cases, which pass.
		PriceBookVersionView v1 = inEthiopia(() -> this.pricingAdministration.createDraft(this.serviceCode,
				json(priceBook("300.00", "1414.50", "724.50", "690.00")), "First prices (illustrative)", MAKER));
		assertThat(v1.status()).isEqualTo(Status.DRAFT);
		PriceTestRun makersRun = runTestCases(v1);
		assertThat(makersRun.passed()).isTrue();
		assertThat(makersRun.supersedes()).isNull();
		assertThat(makersRun.results()).extracting(PriceTestCaseResult::name, PriceTestCaseResult::outcome,
				PriceTestCaseResult::expectedTotal, result -> result.actual().total())
			.containsExactly(
					tuple("three-bedrooms-four-hours-laundry", Outcome.PASSED, etb("1414.50"), etb("1414.50")),
					tuple("one-bedroom-two-hours", Outcome.PASSED, etb("724.50"), etb("724.50")),
					tuple("minimum-charge", Outcome.PASSED, etb("690.00"), etb("690.00")));

		// Maker-checker: the maker sends it for approval and cannot approve it; a second operator does.
		PriceBookVersionView submitted = inEthiopia(
				() -> this.pricingAdministration.submitForApproval(this.serviceCode, v1.versionId(), null, MAKER));
		assertThat(submitted.status()).isEqualTo(Status.PENDING_APPROVAL);
		PriceTestRun checkersRun = runTestCases(v1);
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.pricingAdministration.approve(this.serviceCode, v1.versionId(),
					checkersRun.fingerprint(), MAKER)))
			.satisfies(rejected -> assertThat(rejected.guard()).isEqualTo("approver-is-not-maker"));
		PriceBookVersionView published = approve(v1, checkersRun);
		assertThat(published.status()).isEqualTo(Status.PUBLISHED);
		assertThat(published.ref().number()).isEqualTo(1);
		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(this.serviceCode, NOW)))
			.contains(published.version());

		// Submission and approval are audited with who acted and the test run that was reviewed.
		List<AuditEntry> audit = inEthiopia(() -> this.auditLog.entriesFor(ETHIOPIA,
				ConfigVersionLifecycle.RECORD_TYPE, v1.versionId().toString()));
		assertThat(audit).extracting(AuditEntry::action, AuditEntry::actor)
			.containsExactly(tuple("config.version.submitted", MAKER.actor()),
					tuple("config.version.approved", CHECKER.actor()));
		assertThat(audit.getLast().details()).contains(checkersRun.fingerprint(), "3 of 3 passed");
		assertThat(inEthiopia(() -> this.auditLog.entriesFor(ETHIOPIA, ConfigVersionLifecycle.RECORD_TYPE,
				form.versionId().toString())))
			.extracting(AuditEntry::action)
			.containsExactly("config.version.published");
		assertThat(inEthiopia(() -> this.auditLog.verifyChain(ETHIOPIA)).valid()).isTrue();

		// A customer's answers to the form are priced with the published version, and a snapshot records it.
		AnsweredForm answers = inEthiopia(() -> this.forms.answer(this.serviceCode, 1, json(ANSWERS)));
		PriceSnapshotView snapshot = inEthiopia(
				() -> this.pricing.createSnapshot(new PriceRequest("regular", answers, Set.of())));
		assertThat(snapshot.quote().total()).isEqualTo(etb("1414.50"));
		assertThat(snapshot.quote().priceBook()).isEqualTo(published.version());
		assertThat(snapshot.formVersion()).isEqualTo(form.formVersion());

		// Version 2 raises the visit by ETB 50.00 and updates its own test cases. The checker sees
		// each price of version 1's test cases that it changes, with the expected and the new price.
		this.clock.advance(Duration.ofMinutes(5));
		PriceBookVersionView v2 = inEthiopia(() -> this.pricingAdministration.createDraft(this.serviceCode,
				json(priceBook("350.00", "1472.00", "782.00", "690.00")), "Visit up (illustrative)", MAKER));
		inEthiopia(() -> this.pricingAdministration.submitForApproval(this.serviceCode, v2.versionId(), null, MAKER));
		PriceTestRun v2Run = runTestCases(v2);
		assertThat(v2Run.ownTestCasesPassed()).isTrue();
		assertThat(v2Run.supersedes()).isEqualTo(published.ref());
		assertThat(v2Run.failures()).extracting(PriceTestCaseResult::name, PriceTestCaseResult::outcome,
				PriceTestCaseResult::expectedTotal, failure -> failure.actual().total())
			.containsExactly(tuple("three-bedrooms-four-hours-laundry", Outcome.CHANGED, etb("1414.50"), etb("1472.00")),
					tuple("one-bedroom-two-hours", Outcome.CHANGED, etb("724.50"), etb("782.00")));
		assertThat(v2Run.summary()).contains("4 of 6 passed");
		// The approval is bound to the run the checker reviewed: a fingerprint of another run (here
		// version 1's) is refused, and version 2 still waits for approval.
		assertThatExceptionOfType(ConfigVersionConflictException.class).isThrownBy(() -> approve(v2, checkersRun));
		assertThat(inEthiopia(() -> this.pricingAdministration.get(this.serviceCode, v2.versionId())).status())
			.isEqualTo(Status.PENDING_APPROVAL);
		PriceBookVersionView v2Published = approve(v2, v2Run);
		assertThat(v2Published.ref().number()).isEqualTo(2);

		// Both versions are kept; new prices come from version 2, and the snapshot still reproduces version 1's.
		assertThat(inEthiopia(() -> this.pricingAdministration.history(this.serviceCode)))
			.extracting(version -> version.ref().number())
			.containsExactly(1, 2);
		PriceQuote now = inEthiopia(() -> this.pricing.quote(new PriceRequest("regular", answers, Set.of())));
		assertThat(now.total()).isEqualTo(etb("1472.00"));
		assertThat(now.priceBook()).isEqualTo(v2Published.version());
		assertThat(inEthiopia(() -> this.pricing.reproduce(snapshot.id()))).isEqualTo(snapshot.quote());
	}

	@Test
	void aPriceBookWhoseOwnTestCaseFailsIsNotPublished() {
		inEthiopia(() -> {
			this.catalogue.createService(new NewService(this.serviceCode, "cleaning", "standard",
					Set.of(ServiceModel.ONE_TIME_VISIT), 99, true, TEXTS), MAKER.actor());
			this.catalogue.addVariant(this.serviceCode, new NewVariant("regular", 1, TEXTS));
			this.catalogue.addVariant(this.serviceCode, new NewVariant("deep", 2, TEXTS));
			ServiceFormView draft = this.forms.createDraft(this.serviceCode, houseCleaningForm(), "First form", MAKER);
			this.forms.publish(this.serviceCode, draft.versionId(), null, MAKER);
		});
		// The maker expects ETB 1400.00 for the big home; the book gives ETB 1414.50.
		PriceBookVersionView draft = inEthiopia(() -> this.pricingAdministration.createDraft(this.serviceCode,
				json(priceBook("300.00", "1400.00", "724.50", "690.00")), "Wrong expectation", MAKER));

		PriceTestRun run = runTestCases(draft);
		assertThat(run.passed()).isFalse();
		assertThat(run.failures()).singleElement().satisfies(failure -> {
			assertThat(failure.name()).isEqualTo("three-bedrooms-four-hours-laundry");
			assertThat(failure.outcome()).isEqualTo(Outcome.CHANGED);
			assertThat(failure.expectedTotal()).isEqualTo(etb("1400.00"));
			assertThat(failure.actual().total()).isEqualTo(etb("1414.50"));
		});
		assertThatExceptionOfType(PriceTestCasesFailedException.class).isThrownBy(() -> inEthiopia(
				() -> this.pricingAdministration.submitForApproval(this.serviceCode, draft.versionId(), null, MAKER)));
		assertThat(inEthiopia(() -> this.pricingAdministration.get(this.serviceCode, draft.versionId())).status())
			.isEqualTo(Status.DRAFT);
		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(this.serviceCode, NOW))).isEmpty();
	}

	private PriceTestRun runTestCases(PriceBookVersionView version) {
		return inEthiopia(() -> this.pricingAdministration.runTestCases(this.serviceCode, version.versionId()));
	}

	private PriceBookVersionView approve(PriceBookVersionView version, PriceTestRun reviewed) {
		return inEthiopia(() -> this.pricingAdministration.approve(this.serviceCode, version.versionId(),
				reviewed.fingerprint(), CHECKER));
	}

	private static Money etb(String amount) {
		return Money.of(amount, "ETB");
	}

	private static JsonNode json(String text) {
		return ConfigContent.parse(text).tree();
	}

	/** The illustrative house-cleaning form the catalogue seeds for Ethiopia. */
	private static JsonNode houseCleaningForm() {
		try (InputStream input = CleaningServicePublishingExitCriterionIntegrationTest.class
			.getResourceAsStream("/catalogue/illustrative-forms/ET/house-cleaning.json")) {
			return JsonMapper.shared().readTree(input);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
