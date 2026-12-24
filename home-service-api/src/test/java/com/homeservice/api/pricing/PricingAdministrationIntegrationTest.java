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
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.catalogue.forms.PricingDimensions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.time.TestClock;

/**
 * Price books as versioned configuration in the real application (Plan P0.23): price test cases
 * block publishing on an unexpected change unless a second staff member approves, the book must
 * match the catalogue and the form, and the Admin preview prices any version. Prices are
 * illustrative.
 */
@IntegrationTest
class PricingAdministrationIntegrationTest {

	static final Instant START = Instant.parse("2030-03-01T06:00:00Z");

	@Autowired
	PricingAdministration administration;

	@Autowired
	PricingService pricing;

	@Autowired
	CatalogueAdministration catalogue;

	@Autowired
	ServiceForms forms;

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

	// --- Done when: publishing a version that breaks a test case is refused without approval ---

	@Test
	void aVersionWhoseTestCasesPassIsPublishedDirectly() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook());

		PriceTestRun run = inEthiopia(() -> this.administration.runTestCases(service(), draft.versionId()));
		PriceBookVersionView published = inEthiopia(
				() -> this.administration.publish(service(), draft.versionId(), null, MAKER));

		assertThat(run.passed()).isTrue();
		assertThat(run.supersedes()).isNull();
		assertThat(published.status()).isEqualTo(Status.PUBLISHED);
		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(service(), START))).contains(published.version());
	}

	@Test
	void aVersionThatBreaksItsOwnTestCaseIsRefusedUntilASecondStaffMemberApprovesIt() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView draft = draft(priceBook("300.00", "1400.00"));

		assertThatExceptionOfType(PriceTestCasesFailedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.administration.publish(service(), draft.versionId(), null, MAKER)))
			.satisfies(ex -> {
				assertThat(ex.run().failures()).singleElement().satisfies(failure -> {
					assertThat(failure.name()).isEqualTo("three-bedrooms-four-hours");
					assertThat(failure.outcome()).isEqualTo(PriceTestCaseResult.Outcome.CHANGED);
					assertThat(failure.expectedTotal()).isEqualTo(Money.of("1400.00", "ETB"));
					assertThat(failure.actual().total()).isEqualTo(Money.of("1414.50", "ETB"));
				});
			});
		assertThat(inEthiopia(() -> this.administration.get(service(), draft.versionId())).status())
			.isEqualTo(Status.DRAFT);
		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(service(), START))).isEmpty();

		inEthiopia(() -> this.administration.submitForApproval(service(), draft.versionId(), null, MAKER));
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.administration.approve(service(), draft.versionId(), MAKER)))
			.satisfies(ex -> assertThat(ex.guard()).isEqualTo("approver-is-not-maker"));
		PriceBookVersionView approved = inEthiopia(
				() -> this.administration.approve(service(), draft.versionId(), CHECKER));

		assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(service(), START))).contains(approved.version());
	}

	@Test
	void aPriceThePublishedVersionsTestCaseCoversCannotChangeWithoutApproval() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView v1 = draft(priceBook());
		inEthiopia(() -> this.administration.publish(service(), v1.versionId(), null, MAKER));
		this.clock.advance(Duration.ofMinutes(1));
		// Version 2 raises the visit by ETB 100 and updates its own test case to match.
		PriceBookVersionView v2 = draft(priceBook("400.00", "1529.50"));

		PriceTestRun run = inEthiopia(() -> this.administration.runTestCases(service(), v2.versionId()));

		assertThat(run.supersedes()).isEqualTo(v1.ref());
		assertThat(run.results()).extracting(PriceTestCaseResult::definedIn, PriceTestCaseResult::outcome)
			.containsExactly(tuple(v2.ref(), PriceTestCaseResult.Outcome.PASSED),
					tuple(v1.ref(), PriceTestCaseResult.Outcome.CHANGED));
		assertThatExceptionOfType(PriceTestCasesFailedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.administration.publish(service(), v2.versionId(), null, MAKER)));

		inEthiopia(() -> this.administration.submitForApproval(service(), v2.versionId(), null, MAKER));
		inEthiopia(() -> this.administration.approve(service(), v2.versionId(), CHECKER));

		assertThat(inEthiopia(() -> this.pricing.findPriceBookInEffect(service(), this.clock.instant())))
			.contains(inEthiopia(() -> this.administration.get(service(), v2.versionId())).version());
	}

	@Test
	void anUnchangedPriceCanBePublishedDirectlyOverAPublishedVersion() {
		this.fixtures.createServiceWithForm();
		PriceBookVersionView v1 = draft(priceBook());
		inEthiopia(() -> this.administration.publish(service(), v1.versionId(), null, MAKER));
		this.clock.advance(Duration.ofMinutes(1));
		// Same prices, one more label language.
		PriceBookVersionView v2 = draft(priceBook().replace("\"labels\": {\"en\": \"Illustrative visit\"}",
				"\"labels\": {\"en\": \"Illustrative visit\", \"am\": \"ጉብኝት\"}"));

		assertThat(inEthiopia(() -> this.administration.publish(service(), v2.versionId(), null, MAKER)).status())
			.isEqualTo(Status.PUBLISHED);
	}

	// --- The book matches the catalogue ---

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
	void aBookIsPublishedOnlyWhenTheFormInEffectGivesItsDimensions() {
		this.fixtures.createService();
		PriceBookVersionView draft = draft(priceBook());

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.administration.publish(service(), draft.versionId(), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems()).singleElement().asString().contains("has no form in effect"));
	}

	@Test
	void aDimensionOrCodeTheFormDoesNotGiveIsRefused() {
		this.fixtures.createServiceWithForm();
		String content = priceBook().replace("\"has_pets\": \"FLAG\"", "\"has_pets\": \"CODE\", \"floors\": \"COUNT\"")
			.replace("\"includes\": \"laundry\"", "\"includes\": \"sauna\"");
		PriceBookVersionView draft = draft(content);

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> inEthiopia(() -> this.administration.publish(service(), draft.versionId(), null, MAKER)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactly(
					"/dimensions/floors: form catalogue.form/" + service() + "/1 has no such dimension",
					"/dimensions/has_pets: form catalogue.form/" + service() + "/1 gives a FLAG, not a CODE",
					"rule laundry: dimension 'extras' of form catalogue.form/" + service() + "/1 has no code 'sauna'"));
	}

	@Test
	void aBookInAnotherCurrencyThanTheMarketsIsNotSaved() {
		this.fixtures.createService();

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> draft(priceBook().replace("\"currency\": \"ETB\"", "\"currency\": \"UGX\"")))
			.satisfies(ex -> assertThat(ex.problems()).contains("/currency: must be the market's currency, ETB, not UGX"));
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
