package com.homeservice.api.pricing;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.catalogue.AnsweredForm;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.CatalogueText;
import com.homeservice.api.catalogue.NewService;
import com.homeservice.api.catalogue.NewVariant;
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

import tools.jackson.databind.JsonNode;

/**
 * A fresh test service in Ethiopia for each integration test: variants {@code regular} and
 * {@code deep} and a published copy of the illustrative house-cleaning form, so a price book can
 * be published and real answers priced. Configuration versions are kept for good, so every test
 * uses its own service code; the service itself is deleted afterwards. Every price here is
 * <b>illustrative</b> (Design §5.2).
 */
final class PricingFixtures {

	/** The seeded Ethiopia market (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("test-pricing-maker"), "admin-console");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("test-pricing-checker"), "admin-console");

	static final List<CatalogueText> TEXTS = List.of(new CatalogueText("en", "Test entry", "Fake test data.", false),
			new CatalogueText("am", "የሙከራ ግቤት", "የሙከራ መረጃ።", true));

	/**
	 * An illustrative price book for the house-cleaning form: visit 300, ETB 150 per bedroom,
	 * ETB 90 per hour, laundry ETB 120, deep cleaning ETB 250, a minimum of ETB 600, 25% on public
	 * holidays, rounding to 1 ETB and 15% tax added.
	 */
	static String priceBook(String visit, String testCaseTotal) {
		return PriceBookJson.book("ETB",
				Map.of("bedrooms", "COUNT", "hours", "COUNT", "extras", "CODES", "has_pets", "FLAG"),
				List.of(PriceBookJson.base("visit", visit),
						PriceBookJson.rule("BASE", "laundry", "\"amount\": \"120.00\", \"when\": {\"dimensions\": "
								+ "[{\"dimension\": \"extras\", \"includes\": \"laundry\"}]}"),
						PriceBookJson.rule("BASE", "deep", "\"amount\": \"250.00\", \"when\": {\"variants\": [\"deep\"]}"),
						PriceBookJson.rule("PER_UNIT", "bedrooms", "\"dimension\": \"bedrooms\", \"rate\": \"150.00\""),
						PriceBookJson.rule("PER_UNIT", "hours", "\"dimension\": \"hours\", \"rate\": \"90.00\""),
						PriceBookJson.rule("MINIMUM", "minimum", "\"amount\": \"600.00\""),
						PriceBookJson.rule("SURCHARGE", "holiday",
								"\"percent\": \"25\", \"when\": {\"conditions\": [\"PUBLIC_HOLIDAY\"]}"),
						PriceBookJson.rounding("1", "HALF_UP", "HALF_UP"),
						PriceBookJson.tax("vat", "15", false, "HALF_UP")),
				List.of(PriceBookJson.testCase("three-bedrooms-four-hours", "regular",
						"{\"bedrooms\": 3, \"hours\": 4, \"extras\": [\"laundry\"]}", testCaseTotal)));
	}

	/** {@link #priceBook} with a visit of ETB 300: the test case's total is ETB 1414.50. */
	static String priceBook() {
		return priceBook("300.00", "1414.50");
	}

	/** Answers to the house-cleaning form: a villa, 3 bedrooms, 4 hours, laundry. */
	static final String ANSWERS = "{\"property_type\": \"villa\", \"bedrooms\": 3, \"bathrooms\": 2, "
			+ "\"has_pets\": false, \"duration\": \"hours\", \"hours\": 4, \"extras\": [\"laundry\"], "
			+ "\"materials\": \"provider\"}";

	final String serviceCode = "test-pricing-" + Long.toString(System.nanoTime(), 36);

	private final CatalogueAdministration catalogue;

	private final ServiceForms forms;

	private final JdbcClient jdbc;

	PricingFixtures(CatalogueAdministration catalogue, ServiceForms forms, JdbcClient jdbc) {
		this.catalogue = catalogue;
		this.forms = forms;
		this.jdbc = jdbc;
	}

	/** Creates the service with its variants, without a form. */
	PricingFixtures createService() {
		inEthiopia(() -> catalogue.createService(new NewService(serviceCode, "cleaning", "standard",
				Set.of(ServiceModel.ONE_TIME_VISIT), 99, true, TEXTS), MAKER.actor()));
		inEthiopia(() -> catalogue.addVariant(serviceCode, new NewVariant("regular", 1, TEXTS)));
		inEthiopia(() -> catalogue.addVariant(serviceCode, new NewVariant("deep", 2, TEXTS)));
		return this;
	}

	/** Creates the service and publishes the illustrative form for it, in effect now. */
	PricingFixtures createServiceWithForm() {
		return createServiceWithForm(seedForm());
	}

	/** Creates the service and publishes this form for it, in effect now. */
	PricingFixtures createServiceWithForm(JsonNode form) {
		createService();
		publishForm(form);
		return this;
	}

	/** Publishes the next version of the service's form, in effect now. */
	ServiceFormView publishForm(JsonNode form) {
		return inEthiopia(() -> {
			ServiceFormView draft = forms.createDraft(serviceCode, form, "Test form", MAKER);
			return forms.publish(serviceCode, draft.versionId(), null, MAKER);
		});
	}

	/** {@link #ANSWERS} validated against version 1 of the form. */
	AnsweredForm answers() {
		return answers(1);
	}

	/** {@link #ANSWERS} validated against a published version of the form. */
	AnsweredForm answers(int formVersion) {
		return inEthiopia(() -> forms.answer(serviceCode, formVersion, json(ANSWERS)));
	}

	/**
	 * Publishes a price book version the usual way: the maker creates and submits it, the checker
	 * reviews its test run and approves it.
	 */
	static PriceBookVersionView publish(PricingAdministration administration, String serviceCode, String content) {
		return inEthiopia(() -> {
			PriceBookVersionView draft = administration.createDraft(serviceCode, json(content), "Illustrative", MAKER);
			administration.submitForApproval(serviceCode, draft.versionId(), null, MAKER);
			return approve(administration, serviceCode, draft);
		});
	}

	/** The checker reviews the version's test run and approves it. */
	static PriceBookVersionView approve(PricingAdministration administration, String serviceCode,
			PriceBookVersionView version) {
		return inEthiopia(() -> {
			PriceTestRun reviewed = administration.runTestCases(serviceCode, version.versionId());
			return administration.approve(serviceCode, version.versionId(), reviewed.fingerprint(), CHECKER);
		});
	}

	/** The seed form with its {@code bedrooms} question setting dimension {@code rooms} instead. */
	static JsonNode formWithRoomsNotBedrooms() {
		return editedSeedForm("\"unit\":\"room\",\"dimension\":\"bedrooms\"",
				"\"unit\":\"room\",\"dimension\":\"rooms\"");
	}

	/**
	 * The seed form with its {@code household_size} question (dimension {@code people}, which
	 * {@link #priceBook} does not read) marked {@code child_or_elderly}.
	 */
	static JsonNode formWithChildOrElderlyHouseholdSize() {
		return editedSeedForm("\"unit\":\"person\",\"dimension\":\"people\"",
				"\"unit\":\"person\",\"dimension\":\"people\",\"sensitivity\":\"child_or_elderly\"");
	}

	/** {@link #ANSWERS} with a household of 3 as well. */
	static final String ANSWERS_WITH_HOUSEHOLD = ANSWERS.replace("\"bathrooms\": 2, ",
			"\"bathrooms\": 2, \"household_size\": 3, ");

	/** Answers validated against a published version of the form. */
	AnsweredForm answers(int formVersion, String answers) {
		return inEthiopia(() -> forms.answer(serviceCode, formVersion, json(answers)));
	}

	/** The seed form with its {@code bedrooms} question marked sensitive. */
	static JsonNode formWithSensitiveBedrooms() {
		return editedSeedForm("\"unit\":\"room\",\"dimension\":\"bedrooms\"",
				"\"unit\":\"room\",\"dimension\":\"bedrooms\",\"sensitivity\":\"sensitive\"");
	}

	private static JsonNode editedSeedForm(String from, String to) {
		String text = seedForm().toString();
		if (!text.contains(from)) {
			throw new AssertionError("The seed form no longer contains " + from);
		}
		return json(text.replace(from, to));
	}

	void deleteService() {
		// The configuration versions and snapshots stay (they are kept for good); their key is unique.
		jdbc.sql("delete from services where code = ?").param(serviceCode).update();
	}

	static JsonNode json(String text) {
		return ConfigContent.parse(text).tree();
	}

	static JsonNode seedForm() {
		try (InputStream input = PricingFixtures.class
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

	static <T> T inUganda(Supplier<T> operation) {
		return MarketScope.call(UGANDA, operation);
	}

}
