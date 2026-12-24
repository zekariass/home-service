package com.homeservice.api.catalogue;

import static com.homeservice.api.catalogue.CatalogueSeed.ETHIOPIA;
import static com.homeservice.api.catalogue.CatalogueSeed.HOUSE_CLEANING_CODE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.catalogue.forms.AnswerError;
import com.homeservice.api.catalogue.forms.AnswerErrorCode;
import com.homeservice.api.catalogue.forms.FormRewording;
import com.homeservice.api.catalogue.forms.FormValidation;
import com.homeservice.api.catalogue.forms.FormVectors;
import com.homeservice.api.catalogue.forms.InvalidFormAnswersException;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Service forms as versioned configuration, and server-side validation of answers against the
 * version they were given to (Plan P0.21): the shared vectors through the whole server path,
 * answers stored with their form version, and rewording a published form changing no dimension.
 */
@IntegrationTest
class ServiceFormsIntegrationTest {

	static final ConfigAction EDITOR = ConfigAction.by(Actor.staff("test-form-editor"), "admin-console");

	@Autowired
	ServiceForms forms;

	@Autowired
	CatalogueAdministration administration;

	@Autowired
	JdbcClient jdbc;

	private final String serviceCode = "test-form-" + Long.toString(System.nanoTime(), 36);

	private boolean serviceCreated;

	@AfterEach
	void removeTestService() {
		// The form versions stay (configuration history is kept for good); their key is unique to the test.
		jdbc.sql("delete from services where code = ? or code like ?").param(serviceCode).param(serviceCode + "-%")
			.update();
	}

	@Test
	void theIllustrativeServiceHasItsSeedFormInEffect() throws IOException {
		ServiceFormView form = inEthiopia(() -> forms.findFormInEffect(HOUSE_CLEANING_CODE)).orElseThrow();

		assertThat(form.formVersion()).isEqualTo(new ConfigVersionRef("catalogue.form", HOUSE_CLEANING_CODE, 1));
		assertThat(form.status()).isEqualTo(Status.PUBLISHED);
		assertThat(ConfigContent.of(form.definition())).isEqualTo(ConfigContent.of(seedForm()));
		assertThat(form.form().dimensions()).extracting(spec -> spec.key())
			.containsExactly("property_type", "bedrooms", "bathrooms", "people", "has_pets", "duration", "hours",
					"extras", "materials_supplied_by");
	}

	@Test
	void validAnswersAreStoredWithTheirFormVersionAndDimensions() {
		JsonNode answers = json("""
				{"property_type": "villa", "bedrooms": 3, "bathrooms": 2, "has_pets": false,
				 "duration": "hours", "hours": 4, "extras": ["windows", "laundry"], "materials": "provider"}""");

		AnsweredForm answered = inEthiopia(() -> forms.answer(HOUSE_CLEANING_CODE, 1, answers));

		assertThat(answered.formVersion()).isEqualTo(new ConfigVersionRef("catalogue.form", HOUSE_CLEANING_CODE, 1));
		assertThat(answered.dimensions().json()).isEqualTo(Map.of("property_type", "villa", "bedrooms", 3L,
				"bathrooms", 2L, "has_pets", false, "duration", "hours", "hours", 4L, "extras",
				List.of("laundry", "windows"), "materials_supplied_by", "provider"));
		assertThat(answered.answers().get("extras").toString()).isEqualTo("[\"laundry\",\"windows\"]");
	}

	@Test
	void invalidAnswersAreRejectedOnTheServer() {
		JsonNode answers = json("""
				{"property_type": "castle", "bedrooms": 11, "has_pets": "no", "hours": 4, "colour": "red"}""");

		assertThatThrownBy(() -> inEthiopia(() -> forms.answer(HOUSE_CLEANING_CODE, 1, answers)))
			.isInstanceOfSatisfying(InvalidFormAnswersException.class, ex -> assertThat(ex.errors()).containsExactly(
					new AnswerError("property_type", AnswerErrorCode.UNKNOWN_OPTION),
					new AnswerError("bedrooms", AnswerErrorCode.ABOVE_MAXIMUM),
					new AnswerError("bathrooms", AnswerErrorCode.REQUIRED),
					new AnswerError("has_pets", AnswerErrorCode.WRONG_TYPE),
					new AnswerError("duration", AnswerErrorCode.REQUIRED),
					new AnswerError("hours", AnswerErrorCode.HIDDEN),
					new AnswerError("materials", AnswerErrorCode.REQUIRED),
					new AnswerError("colour", AnswerErrorCode.UNKNOWN_QUESTION)));
	}

	/**
	 * Every shared vector, through the whole server path: the form stored and published as
	 * configuration (canonical JSON, decimals as BigDecimal), read back and validated. Each invalid
	 * answer is rejected with the vector's errors, the ones the TypeScript validator must give.
	 */
	@Test
	void theServerGivesEveryVectorsResultForAPublishedForm() {
		Map<String, String> serviceOfForm = new HashMap<>();
		FormVectors.ROOT.path("forms").propertyStream().forEach(form -> {
			String code = serviceCode + "-" + serviceOfForm.size();
			createService(code);
			inEthiopia(() -> {
				ServiceFormView draft = forms.createDraft(code, form.getValue(), "Test version", EDITOR);
				return forms.publish(code, draft.versionId(), null, EDITOR);
			});
			serviceOfForm.put(form.getKey(), code);
		});

		FormVectors.ROOT.path("answerVectors").valueStream().forEach(vector -> {
			String code = serviceOfForm.get(vector.path("form").asString());
			FormValidation result = inEthiopia(() -> forms.check(code, 1, vector.get("answers")));
			List<AnswerError> expected = FormVectors.errors(vector);
			assertThat(result.errors()).as(vector.path("id").asString()).containsExactlyElementsOf(expected);
			if (expected.isEmpty()) {
				assertThat(FormVectors.comparable(result.dimensions().json())).as(vector.path("id").asString())
					.isEqualTo(FormVectors.comparable(vector.get("dimensions")));
			}
		});
	}

	/** Plan P0.21 done-when: rewording a field changes no price. */
	@Test
	void publishingARewordedFormChangesNoDimensionOfAnyAnswer() {
		JsonNode original = FormVectors.form("all-types");
		int before = publish(original);
		int after = publish(FormRewording.reword(original));

		ServiceFormView reworded = inEthiopia(() -> forms.getPublishedForm(serviceCode, after));
		assertThat(after).isGreaterThan(before);
		assertThat(ConfigContent.of(reworded.definition())).isNotEqualTo(ConfigContent.of(original));
		validAnswers().forEach(answers -> {
			AnsweredForm v1 = inEthiopia(() -> forms.answer(serviceCode, before, answers));
			AnsweredForm v2 = inEthiopia(() -> forms.answer(serviceCode, after, answers));
			assertThat(v2.dimensions()).isEqualTo(v1.dimensions());
			assertThat(v2.answers()).isEqualTo(v1.answers());
		});
	}

	@Test
	void storedAnswersKeepTheirFormVersionAfterANewOneIsPublished() {
		JsonNode v1 = FormVectors.form("all-types");
		int first = publish(v1);
		JsonNode answers = validAnswers().get(0);
		AnsweredForm stored = inEthiopia(() -> forms.answer(serviceCode, first, answers));

		int second = publish(withNewRequiredQuestion(v1));

		assertThat(inEthiopia(() -> forms.findFormInEffect(serviceCode)).orElseThrow().number()).isEqualTo(second);
		AnsweredForm again = inEthiopia(() -> forms.reanswer(stored.formVersion(), stored.answers()));
		assertThat(again.formVersion().number()).isEqualTo(first);
		assertThat(again.dimensions()).isEqualTo(stored.dimensions());
		assertThat(inEthiopia(() -> forms.check(serviceCode, second, answers)).errors())
			.containsExactly(new AnswerError("rooms_to_skip", AnswerErrorCode.REQUIRED));
	}

	@Test
	void anInvalidDefinitionCannotBeSavedAsADraft() {
		createService();
		ObjectNode broken = (ObjectNode) FormVectors.form("all-types").deepCopy();
		((ObjectNode) broken.get("questions").get(1)).put("max", 0); // floors: min 1

		assertThatThrownBy(() -> inEthiopia(() -> forms.createDraft(serviceCode, broken, null, EDITOR)))
			.isInstanceOfSatisfying(InvalidConfigContentException.class,
					ex -> assertThat(ex.problems()).contains("questions[1].min: must not be more than max"));
	}

	@Test
	void aDraftCannotBeAnswered() {
		createService();
		ServiceFormView draft = inEthiopia(() -> forms.createDraft(serviceCode, FormVectors.form("all-types"), null,
				EDITOR));

		assertThat(draft.status()).isEqualTo(Status.DRAFT);
		assertThatThrownBy(() -> inEthiopia(() -> forms.answer(serviceCode, draft.number(), validAnswers().get(0))))
			.isInstanceOf(ServiceFormNotFoundException.class);
		assertThat(inEthiopia(() -> forms.findFormInEffect(serviceCode))).isEmpty();
	}

	@Test
	void onlyAServiceOfTheMarketCanHaveAForm() {
		assertThatThrownBy(() -> inEthiopia(() -> forms.createDraft("test-no-such-service", FormVectors.form("all-types"),
				null, EDITOR)))
			.isInstanceOf(ServiceNotFoundException.class);
		assertThatThrownBy(() -> MarketScope.call(CatalogueSeed.UGANDA,
				() -> forms.createDraft(HOUSE_CLEANING_CODE, FormVectors.form("all-types"), null, EDITOR)))
			.isInstanceOf(ServiceNotFoundException.class);
	}

	/** Publishes a definition as the next version of the test service's form. */
	private int publish(JsonNode definition) {
		if (!serviceCreated) {
			createService();
		}
		return inEthiopia(() -> {
			ServiceFormView draft = forms.createDraft(serviceCode, definition, "Test version", EDITOR);
			return forms.publish(serviceCode, draft.versionId(), null, EDITOR).number();
		});
	}

	private void createService() {
		serviceCreated = true;
		createService(serviceCode);
	}

	private void createService(String code) {
		inEthiopia(() -> administration.createService(new NewService(code, "cleaning", "standard",
				Set.of(ServiceModel.ONE_TIME_VISIT), 99, true,
				List.of(new CatalogueText("en", "Test service", "Fake test data.", false))), EDITOR.actor()));
	}

	private static JsonNode withNewRequiredQuestion(JsonNode definition) {
		ObjectNode changed = (ObjectNode) definition.deepCopy();
		ObjectNode question = ((ArrayNode) changed.get("questions")).addObject();
		question.put("id", "rooms_to_skip").put("type", "number").put("required", true).put("min", 0).put("max", 5)
			.put("unit", "room");
		((ArrayNode) changed.get("ui").get("sections").get(0).get("questions")).add("rooms_to_skip");
		((ObjectNode) changed.get("ui").get("questions")).putObject("rooms_to_skip")
			.putObject("label")
			.putObject("en")
			.put("text", "Rooms to skip");
		return changed;
	}

	private static List<JsonNode> validAnswers() {
		return FormVectors.ROOT.path("answerVectors").valueStream()
			.filter(vector -> vector.path("errors").isEmpty() && "all-types".equals(vector.path("form").asString()))
			.map(vector -> vector.get("answers"))
			.toList();
	}

	private static JsonNode seedForm() throws IOException {
		try (InputStream input = ServiceFormsIntegrationTest.class
			.getResourceAsStream("/catalogue/illustrative-forms/ET/house-cleaning.json")) {
			return new tools.jackson.databind.json.JsonMapper().readTree(input);
		}
	}

	private static JsonNode json(String text) {
		return new tools.jackson.databind.json.JsonMapper().readTree(text);
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

}
