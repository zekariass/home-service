package com.homeservice.api.pricing;

import static com.homeservice.api.pricing.PricingFixtures.CHECKER;
import static com.homeservice.api.pricing.PricingFixtures.MAKER;
import static com.homeservice.api.pricing.PricingFixtures.inEthiopia;
import static com.homeservice.api.pricing.PricingFixtures.json;
import static com.homeservice.api.pricing.PricingFixtures.priceBook;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigApprovalDeniedException;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.catalogue.forms.PricingDimensions;
import com.homeservice.api.pricing.PriceTestCaseResult.Outcome;
import com.homeservice.api.pricing.PricingConfigTypes.PriceBookType;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.time.TestClock;

/**
 * Price books as versioned configuration in the real application (Plan P0.23): every version is
 * published through maker-checker approval (Design §9.2), the checker approves the price test run
 * they reviewed, with every changed or removed test case of the version it supersedes
 * (Design §5.6), and the book must match the catalogue and the form. Prices are illustrative.
 */
@IntegrationTest
class PricingAdministrationIntegrationTest {

	static final Instant START = Instant.parse("2030-03-01T06:00:00Z");

	static final String TEST_CASE = "three-bedrooms-four-hours";

	@Autowired
	PricingAdministration administration;

	@Autowired
	PricingService pricing;

	@Autowired
	CatalogueAdministration catalogue;

	@Autowired
	ServiceForms forms;

	@Autowired
	ConfigVersions versions;

	@Autowired
	PriceBookType type;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	PricingFixtures fixtures;

	@BeforeEach
	void freshServiceAndFixedTime() {
		this.clock.fixAt(START);
		this.fixtures = new PricingFixtures(this.catalogue, this.forms, this.jdbc);
	}

	@AfterEach
	void cleanUp() {
		this.fixtures.deleteService();
		this.clock.useSystemTime();
	}

	String service() {
		return this.fixtures.serviceCode;
	}

	PriceBookVersionView draft(String content) {
		return inEthiopia(() -> this.administration.createDraft(service(), json(content), "Illustrative", MAKER));
	}

	PriceBookVersionView publish(String content) {
		return PricingFixtures.publish(this.administration, service(), content);
	}

	PriceBookVersionView submit(PriceBookVersionView draft) {
		return inEthiopia(() -> this.administration.submitForApproval(service(), draft.versionId(), null, MAKER));
	}

	PriceTestRun run(PriceBookVersionView version) {
		return inEthiopia(() -> this.administration.runTestCases(service(), version.versionId()));
	}

	PriceBookVersionView approve(PriceBookVersionView version, PriceTestRun reviewed) {
		return inEthiopia(
				() -> this.administration.approve(service(), version.versionId(), reviewed.fingerprint(), CHECKER));
	}

	/** The reason recorded with the version's last status change. */
	String lastReason(PriceBookVersionView version) {
		List<StatusHistoryEntry> timeline = inEthiopia(
				() -> this.versions.timeline(this.type.configType(), version.versionId()));
		return String.valueOf(timeline.getLast().reason());
	}

	/** A price book like {@link PricingFixtures#priceBook()} with other test cases (its last property). */
	static String withTestCases(String content, String... testCases) {
		String start = "\"testCases\": [";
		int from = content.indexOf(start);
		if (from < 0 || !content.endsWith("]}")) {
			throw new AssertionError("The test cases are not the last property of " + content);
		}
		return content.substring(0, from) + start + String.join(", ", testCases) + "]}";
	}

	// --- Done when: a version that breaks a test case is not published without approval ---

	@Test
	void everyVersionIsPublishedThroughASecondStaffMembersApproval() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook());

		// The version store refuses to publish it without approval, whatever its test cases say.
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.publish(this.type.configType(), draft.versionId(), null,
					MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approval-not-required"));
		PriceBookVersionView submitted = submit(draft);
		PriceTestRun reviewed = run(draft);
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(
					() -> this.administration.approve(service(), draft.versionId(), reviewed.fingerprint(), MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approver-is-not-maker"));
		PriceBookVersionView approved = approve(draft, reviewed);

		assertThat(submitted.status()).isEqualTo(Status.PENDING_APPROVAL);
		assertThat(reviewed.passed()).isTrue();
		assertThat(reviewed.supersedes()).isNull();
		assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
		assertThat(lastReason(approved)).contains(reviewed.fingerprint(), "1 of 1 passed");
		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(service(), START))).contains(approved.version());
	}

	@Test
	void aVersionCannotBeApprovedOutsideThePricingModule() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook());
		submit(draft);

		// For example after a configuration import: the version store alone skips the test run.
		assertThatExceptionOfType(ConfigApprovalDeniedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.versions.approve(this.type.configType(), draft.versionId(), CHECKER)))
			.withMessageContaining("can only be approved through the pricing module");
		assertThat(inEthiopia(() -> this.administration.get(service(), draft.versionId())).status())
			.isEqualTo(Status.PENDING_APPROVAL);
		assertThat(approve(draft, run(draft)).status()).isEqualTo(Status.PUBLISHED);
	}

	@Test
	void aVersionWhoseOwnTestCaseFailsIsNotSentForApproval() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook("300.00", "1400.00"));

		assertThatExceptionOfType(PriceTestCasesFailedException.class).isThrownBy(() -> submit(draft))
			.satisfies(ex -> assertThat(ex.run().failures()).singleElement().satisfies(failure -> {
				assertThat(failure.name()).isEqualTo(TEST_CASE);
				assertThat(failure.outcome()).isEqualTo(Outcome.CHANGED);
				assertThat(failure.expectedTotal()).isEqualTo(Money.of("1400.00", "ETB"));
				assertThat(failure.actual().total()).isEqualTo(Money.of("1414.50", "ETB"));
			}));
		assertThat(inEthiopia(() -> this.administration.get(service(), draft.versionId())).status())
			.isEqualTo(Status.DRAFT);
	}

	@Test
	void aChangedPriceThePublishedVersionsTestCaseCoversIsShownToTheChecker() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView v1 = publish(priceBook());
		this.clock.advance(Duration.ofMinutes(1));
		// Version 2 raises the visit by ETB 100 and updates its own test case to match.
		PriceBookVersionView v2 = draft(priceBook("400.00", "1529.50"));
		submit(v2);

		PriceTestRun reviewed = run(v2);
		PriceBookVersionView approved = approve(v2, reviewed);

		assertThat(reviewed.supersedes()).isEqualTo(v1.ref());
		assertThat(reviewed.results()).extracting(PriceTestCaseResult::definedIn, PriceTestCaseResult::outcome)
			.containsExactly(tuple(v2.ref(), Outcome.PASSED), tuple(v1.ref(), Outcome.CHANGED));
		assertThat(lastReason(approved)).contains("1 of 2 passed", v1.ref() + "#" + TEST_CASE + " CHANGED");
		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(service(), this.clock.instant())))
			.contains(approved.version());
	}

	/**
	 * The two-step bypass: version 2 keeps the prices but replaces the test case, version 3 then
	 * changes the price the replaced test case covered. The checker of version 2 sees the removed
	 * test case.
	 */
	@Test
	void replacingTheTestCasesBeforeChangingAPriceIsShownToTheChecker() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView v1 = publish(priceBook());
		this.clock.advance(Duration.ofMinutes(1));
		String deepOnly = PriceBookJson.testCase("one-bedroom-deep", "deep", "{\"bedrooms\": 1}", "805.00");
		PriceBookVersionView v2 = draft(withTestCases(priceBook(), deepOnly));
		submit(v2);

		PriceTestRun v2Run = run(v2);
		approve(v2, v2Run);
		this.clock.advance(Duration.ofMinutes(1));
		// Version 3 raises the hourly rate, which the deep test case does not use.
		PriceBookVersionView v3 = draft(withTestCases(priceBook().replace("\"rate\": \"90.00\"", "\"rate\": \"95.00\""),
				deepOnly));
		submit(v3);
		PriceTestRun v3Run = run(v3);

		assertThat(v2Run.passed()).isFalse();
		assertThat(v2Run.results()).extracting(PriceTestCaseResult::definedIn, PriceTestCaseResult::name,
				PriceTestCaseResult::outcome)
			.containsExactly(tuple(v2.ref(), "one-bedroom-deep", Outcome.PASSED),
					tuple(v1.ref(), TEST_CASE, Outcome.REMOVED));
		assertThat(lastReason(inEthiopia(() -> this.administration.get(service(), v2.versionId()))))
			.contains(v1.ref() + "#" + TEST_CASE + " REMOVED");
		// Version 3's own run passes, but it too needs a checker.
		assertThat(v3Run.passed()).isTrue();
		assertThat(inEthiopia(() -> this.administration.get(service(), v3.versionId())).status())
			.isEqualTo(Status.PENDING_APPROVAL);
	}

	@Test
	void aTestCaseWhoseInputChangedUnderTheSameNameIsShownToTheChecker() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView v1 = publish(priceBook());
		this.clock.advance(Duration.ofMinutes(1));
		PriceBookVersionView v2 = draft(withTestCases(priceBook(),
				PriceBookJson.testCase(TEST_CASE, "regular", "{\"bedrooms\": 1}", "690.00")));

		assertThat(run(v2).results()).extracting(PriceTestCaseResult::definedIn, PriceTestCaseResult::outcome)
			.containsExactly(tuple(v2.ref(), Outcome.PASSED), tuple(v1.ref(), Outcome.INPUT_CHANGED));
	}

	@Test
	void aSupersededTestCaseForAVariantTheNewVersionNoLongerPricesIsShownToTheChecker() {
		this.fixtures.createServiceWithForm();
		String deepCase = PriceBookJson.testCase("one-bedroom-deep", "deep", "{\"bedrooms\": 1}", "805.00");
		String regularCase = PriceBookJson.testCase(TEST_CASE, "regular",
				"{\"bedrooms\": 3, \"hours\": 4, \"extras\": [\"laundry\"]}", "1414.50");
		PriceBookVersionView v1 = publish(withTestCases(priceBook(), regularCase, deepCase));
		this.clock.advance(Duration.ofMinutes(1));
		// Version 2 stops pricing the deep variant, so it cannot keep that test case.
		String deepRule = PriceBookJson.rule("BASE", "deep", "\"amount\": \"250.00\", \"when\": {\"variants\": [\"deep\"]}");
		String regularOnly = priceBook().replace("[\"regular\", \"deep\"]", "[\"regular\"]");
		assertThat(regularOnly).contains(deepRule + ", ");
		PriceBookVersionView v2 = draft(withTestCases(regularOnly.replace(deepRule + ", ", ""), regularCase));

		PriceTestRun reviewed = run(v2);

		assertThat(reviewed.failures()).singleElement().satisfies(failure -> {
			assertThat(failure.definedIn()).isEqualTo(v1.ref());
			assertThat(failure.name()).isEqualTo("one-bedroom-deep");
			assertThat(failure.outcome()).isEqualTo(Outcome.REMOVED);
			assertThat(failure.actual()).isNull();
		});
	}

	@Test
	void theCheckerApprovesOnlyTheTestRunTheyReviewed() {
		this.fixtures.createServiceWithForm();
		publish(priceBook());
		this.clock.advance(Duration.ofMinutes(1));
		// Version 2 is approved to take effect tomorrow, version 3 the day after.
		Instant tomorrow = this.clock.instant().plus(Duration.ofDays(1));
		PriceBookVersionView v2 = draft(priceBook("400.00", "1529.50"));
		inEthiopia(() -> this.administration.submitForApproval(service(), v2.versionId(), tomorrow, MAKER));
		approve(v2, run(v2));
		PriceBookVersionView v3 = draft(priceBook("500.00", "1644.50"));
		inEthiopia(() -> this.administration.submitForApproval(service(), v3.versionId(), tomorrow.plus(Duration.ofDays(1)),
				MAKER));
		PriceTestRun reviewed = run(v3);

		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> inEthiopia(
					() -> this.administration.approve(service(), v3.versionId(), "0".repeat(64), CHECKER)));
		// Version 2 is cancelled after the checker reviewed version 3's run against it.
		inEthiopia(() -> this.versions.archive(this.type.configType(), v2.versionId(),
				MAKER.because("Illustrative: cancelled")));
		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> approve(v3, reviewed))
			.withMessageContaining("is not the one reviewed");

		PriceTestRun again = run(v3);
		assertThat(again.fingerprint()).isNotEqualTo(reviewed.fingerprint());
		assertThat(approve(v3, again).status()).isEqualTo(Status.PUBLISHED);
	}

	// --- The book matches the catalogue and the form ---

	@Test
	void aBookForAVariantTheServiceDoesNotHaveIsNotSaved() {
		this.fixtures.createService();

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> draft(priceBook().replace("[\"regular\", \"deep\"]",
					"[\"regular\", \"deep\", \"express\"]")))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly(
					"/variants: 'express' is not an active variant of service " + service()));
		assertThat(inEthiopia(() -> this.administration.history(service()))).isEmpty();
	}

	@Test
	void aBookIsSentForApprovalOnlyWhenTheFormInEffectGivesItsDimensions() {
		this.fixtures.createService();
		PriceBookVersionView draft = draft(priceBook());

		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(() -> submit(draft))
			.satisfies(ex -> assertThat(ex.problems()).singleElement().asString().contains("has no form in effect"));
	}

	@Test
	void aDimensionOrCodeTheFormDoesNotGiveIsRefused() {
		this.fixtures.createServiceWithForm();
		String content = priceBook().replace("\"has_pets\": \"FLAG\"", "\"has_pets\": \"CODE\", \"floors\": \"COUNT\"")
			.replace("\"includes\": \"laundry\"", "\"includes\": \"sauna\"");
		PriceBookVersionView draft = draft(content);

		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(() -> submit(draft))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly(
					"/dimensions/floors: form catalogue.form/" + service() + "/1 has no such dimension",
					"/dimensions/has_pets: form catalogue.form/" + service() + "/1 gives a FLAG, not a CODE",
					"rule laundry: dimension 'extras' of form catalogue.form/" + service() + "/1 has no code 'sauna'"));
	}

	@Test
	void approvalChecksTheBookAgainstTheFormInEffectThen() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook());
		submit(draft);
		PriceTestRun reviewed = run(draft);
		this.clock.advance(Duration.ofMinutes(1));
		this.fixtures.publishForm(PricingFixtures.formWithRoomsNotBedrooms());

		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(() -> approve(draft, reviewed))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly(
					"/dimensions/bedrooms: form catalogue.form/" + service() + "/2 has no such dimension"));
		assertThat(inEthiopia(() -> this.administration.get(service(), draft.versionId())).status())
			.isEqualTo(Status.PENDING_APPROVAL);
	}

	@Test
	void aPriceMayNotDependOnASensitiveAnswer() {
		this.fixtures.createServiceWithForm(PricingFixtures.formWithSensitiveBedrooms());
		PriceBookVersionView draft = draft(priceBook());

		assertThatExceptionOfType(InvalidConfigContentException.class).isThrownBy(() -> submit(draft))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/dimensions/bedrooms: form catalogue.form/"
					+ service() + "/1 sets it from question 'bedrooms', which is marked sensitive; a price may not "
					+ "depend on it"));
	}

	@Test
	void aBookInAnotherCurrencyThanTheMarketsIsNotSaved() {
		this.fixtures.createService();

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> draft(priceBook().replace("\"currency\": \"ETB\"", "\"currency\": \"UGX\"")))
			.satisfies(ex -> assertThat(ex.problems()).contains("/currency: must be the market's currency, ETB, not UGX"));
	}

	@Test
	void aLabelInALanguageTheMarketDoesNotOfferIsNotSaved() {
		this.fixtures.createService();

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> draft(priceBook().replace("\"labels\": {\"en\": \"Illustrative visit\"}",
					"\"labels\": {\"en\": \"Illustrative visit\", \"sw\": \"Ziara\"}")))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly("/rules/0/labels/sw: is not a language of the market"));
	}

	// --- The Admin price preview ---

	@Test
	void thePreviewPricesADraftWithoutPublishingIt() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook());
		PriceInput input = new PriceInput("deep", new PricingDimensions(Map.of("bedrooms", new DimensionValue.Count(1))),
				Set.of(PriceCondition.PUBLIC_HOLIDAY));

		PriceQuote quote = inEthiopia(() -> this.administration.preview(service(), draft.versionId(), input));

		// 300 + 150 + 250 = 700; holiday 25% = 175; 875; VAT 131.25; 1006.25.
		assertThat(quote.total()).isEqualTo(Money.of("1006.25", "ETB"));
		assertThat(quote.priceBook()).isEqualTo(draft.version());
		assertThat(inEthiopia(() -> this.administration.get(service(), draft.versionId())).status())
			.isEqualTo(Status.DRAFT);
	}

	@Test
	void anotherServicesVersionIsNotFound() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook());

		assertThatExceptionOfType(PriceBookNotFoundException.class).isThrownBy(() -> inEthiopia(
				() -> this.administration.preview("house-cleaning", draft.versionId(), PriceInput.of("regular",
						PricingDimensions.none()))));
	}

}
