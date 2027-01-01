package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.SKILL;
import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.level;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.training.TrainingFixtures.Provider;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;

/**
 * Module languages (training.yaml Q12, decided by the owner on 2026-12-31): a module counts for
 * certification only when it is in each of the market's certification languages (the training
 * setting {@code certificationLanguages}: Amharic and English in the Ethiopian seed, the register's
 * accepted value) and a native speaker's review of each is recorded. All names and texts are fake.
 */
@IntegrationTest
class TrainingLanguageReviewIntegrationTest {

	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	TrainingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.jdbc.sql("delete from market_languages where market_id = :market and language_code = 'om'")
			.param("market", TrainingFixtures.ETHIOPIA)
			.update();
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void theReviewedLanguagesAreRecordedWithTheVersionAndMustBeOffered() {
		TrainingModuleView drafted = drafted();

		assertThatThrownBy(() -> publish(drafted, List.of("en", "sw")))
			.isInstanceOfSatisfying(TrainingInvalidInputException.class, invalid -> assertThat(invalid.errors())
				.containsExactly(new InputError("/reviewedLanguages/1", "language_not_offered")));

		TrainingModuleView published = publish(drafted, List.of("en"));
		assertThat(published.versions()).singleElement()
			.satisfies(version -> assertThat(version.reviewedLanguages()).containsExactly("en"));
		assertThat(inEthiopia(() -> this.fixtures.library.version(published.id(), 1)).reviewedLanguages())
			.containsExactly("en");
	}

	@Test
	void aModuleWithoutAReviewOfEachMarketLanguageCannotJoinAPath() {
		TrainingModuleView unreviewed = publish(drafted(), List.of());
		TrainingModuleView partly = publish(drafted(), List.of("am"));
		TrainingModuleView reviewed = publish(drafted(), List.of("am", "en"));

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.propose(SKILL, 0,
				List.of(level("level-1", null, reviewed.id(), unreviewed.id(), partly.id())), null, STAFF)))
			.isInstanceOfSatisfying(TrainingInvalidInputException.class,
					invalid -> assertThat(invalid.errors()).containsExactly(
							new InputError("/levels/0/requiredModuleIds/1", "module_languages_not_reviewed"),
							new InputError("/levels/0/requiredModuleIds/2", "module_languages_not_reviewed")));

		assertThat(this.fixtures.path(SKILL, level("level-1", null, reviewed.id())).pathVersion()).isEqualTo(1);
	}

	@Test
	void aModuleAPathRequiresIsNotRepublishedWithoutTheReviews() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		TrainingModuleView current = inEthiopia(() -> this.fixtures.library.get(module.id()));

		assertThatThrownBy(() -> inEthiopia(
				() -> this.fixtures.library.publish(module.id(), current.lockVersion(), null, List.of("en"), STAFF)))
			.isInstanceOfSatisfying(TrainingInvalidInputException.class, invalid -> assertThat(invalid.errors())
				.containsExactly(new InputError("/reviewedLanguages", "language_review_required")));

		assertThat(inEthiopia(() -> this.fixtures.library.publish(module.id(), current.lockVersion(), null,
				List.of("am", "en"), STAFF))
			.currentVersion()).isEqualTo(2);
	}

	@Test
	void aModuleWhoseCurrentVersionLacksAReviewDoesNotCountForAnAward() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		// A version published before reviews were recorded (the migration records none).
		this.fixtures.jdbc.sql("update training_module_versions set reviewed_languages = '[\"en\"]' where module_id = :id")
			.param("id", module.id())
			.update();
		Provider provider = this.fixtures.provider();

		this.fixtures.pass(provider, module.id());

		assertThat(this.fixtures.awardsOf(provider.id())).isEmpty();
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();

		// Reviewed in every market language, it counts.
		this.fixtures.jdbc
			.sql("update training_module_versions set reviewed_languages = '[\"am\",\"en\"]' where module_id = :id")
			.param("id", module.id())
			.update();
		Provider next = this.fixtures.provider();
		this.fixtures.pass(next, module.id());
		assertThat(this.fixtures.awardsOf(next.id())).singleElement()
			.satisfies(award -> assertThat(award.levelCode()).isEqualTo("level-1"));
	}

	@Test
	void aLanguageTheMarketAddsForItsAppsDoesNotStopModulesCounting() {
		TrainingModuleView module = this.fixtures.published(true, false);
		// Afaan Oromo joins the market's app languages (the Ethiopian migration plans it).
		this.fixtures.jdbc.sql("""
				insert into market_languages (market_id, language_code, position)
				select :market, 'om', max(position) + 1 from market_languages where market_id = :market
				""").param("market", TrainingFixtures.ETHIOPIA).update();

		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());

		assertThat(this.fixtures.awardsOf(provider.id())).singleElement()
			.satisfies(award -> assertThat(award.levelCode()).isEqualTo("level-1"));
	}

	@Test
	void noModuleCountsWhileTheCertificationLanguagesAreMissingOrUnsupported() {
		TrainingModuleView module = this.fixtures.published(true, false);
		// Restored by deleteCreated. Afaan Oromo is a platform language, not one of this market's.
		for (String languages : new String[] { "[\"am\",\"en\",\"om\"]", null }) {
			this.fixtures.jdbc.sql("update training_settings set certification_languages = :languages where market_id = :market")
				.param("languages", languages)
				.param("market", TrainingFixtures.ETHIOPIA)
				.update();

			assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.propose(SKILL, 0,
					List.of(level("level-1", null, module.id())), null, STAFF)))
				.isInstanceOfSatisfying(TrainingInvalidInputException.class, invalid -> assertThat(invalid.errors())
					.containsExactly(new InputError("/levels/0/requiredModuleIds/0", "module_languages_not_reviewed")));
		}
	}

	private TrainingModuleView drafted() {
		TrainingModuleView created = this.fixtures.draft(TrainingFixtures.uniqueCode("test-module"), false);
		return inEthiopia(() -> this.fixtures.library.replaceDraft(created.id(), created.lockVersion(),
				TrainingFixtures.content(true, false), STAFF));
	}

	private TrainingModuleView publish(TrainingModuleView drafted, List<String> reviewedLanguages) {
		return inEthiopia(
				() -> this.fixtures.library.publish(drafted.id(), drafted.lockVersion(), null, reviewedLanguages, STAFF));
	}

}
