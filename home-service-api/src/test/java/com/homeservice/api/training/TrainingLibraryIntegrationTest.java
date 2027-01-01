package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.UGANDA;
import static com.homeservice.api.training.TrainingFixtures.content;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.texts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.IntegrationTest;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;

/**
 * The module library through {@link TrainingLibraryService} and the settings through
 * {@link TrainingSettingsService}, against the database: drafts, immutable published versions with
 * their pass marks, retirement, the lock version, the AuditLog and status history, paging, and
 * market scoping. All names and texts are fake.
 */
@IntegrationTest
class TrainingLibraryIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	TrainingSettingsService settings;

	TrainingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aModuleIsCreatedAsAnEmptyDraft() {
		String code = TrainingFixtures.uniqueCode("test-create");

		TrainingModuleView created = this.fixtures.draft(code, true);

		assertThat(created.status()).isEqualTo(TrainingModuleStatus.DRAFT);
		assertThat(created.code()).isEqualTo(code);
		assertThat(created.currentVersion()).isNull();
		assertThat(created.versions()).isEmpty();
		assertThat(created.draft().practicalSignOffRequired()).isTrue();
		assertThat(created.draft().lessons()).isEmpty();
		assertThat(created.createdAt()).isEqualTo(NOW);
		assertThat(history(created.id())).containsExactly("null>DRAFT");
	}

	@Test
	void aCodeIsUsedOnceInAMarket() {
		String code = TrainingFixtures.uniqueCode("test-code");
		TrainingModuleView first = this.fixtures.draft(code, false);

		TrainingModuleCodeTakenException refusal = catchThrowableOfType(TrainingModuleCodeTakenException.class,
				() -> this.fixtures.draft(code, true));

		assertThat(refusal.getBody().getProperties()).containsEntry("moduleId", first.id().toString());
		// Another market has its own codes.
		TrainingModuleView uganda = MarketScope.call(UGANDA, () -> this.fixtures.library.create(
				new NewTrainingModule(code, List.of(new TrainingText("en", "Test module")), List.of(), false), STAFF));
		assertThat(uganda.id()).isNotEqualTo(first.id());
	}

	@Test
	void aModuleNeedsTheMarketsCategoriesAndLanguages() {
		TrainingInvalidInputException refusal = catchThrowableOfType(TrainingInvalidInputException.class,
				() -> inEthiopia(() -> this.fixtures.library.create(new NewTrainingModule(
						TrainingFixtures.uniqueCode("test-bad"), List.of(new TrainingText("xx", "Test")),
						List.of("no-such-category"), false), STAFF)));

		assertThat(refusal.errors()).containsExactlyInAnyOrder(new InputError("/categoryCodes/0", "unknown_category"),
				new InputError("/names/0/language", "unknown_language"));
	}

	@Test
	void theDraftIsReplacedWithTheCurrentLockVersionOnly() {
		TrainingModuleView created = this.fixtures.draft(TrainingFixtures.uniqueCode("test-draft"), false);
		TrainingModuleView drafted = inEthiopia(
				() -> this.fixtures.library.replaceDraft(created.id(), created.lockVersion(), content(true, false), STAFF));

		assertThat(drafted.draft()).isEqualTo(content(true, false));
		assertThat(drafted.lockVersion()).isGreaterThan(created.lockVersion());
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.library.replaceDraft(created.id(),
				created.lockVersion(), content(false, true), STAFF)))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
	}

	@Test
	void anIncompleteDraftIsSavedButNotPublished() {
		TrainingModuleView created = this.fixtures.draft(TrainingFixtures.uniqueCode("test-incomplete"), false);

		TrainingInvalidInputException refusal = catchThrowableOfType(TrainingInvalidInputException.class,
				() -> inEthiopia(() -> this.fixtures.library.publish(created.id(), created.lockVersion(), null, List.of(), STAFF)));

		assertThat(refusal.errors()).contains(new InputError("/content/lessons", "lessons_required"),
				new InputError("/content/quiz", "assessment_required"));
		assertThat(inEthiopia(() -> this.fixtures.library.get(created.id())).status())
			.isEqualTo(TrainingModuleStatus.DRAFT);
	}

	@Test
	void publishingMakesAnImmutableVersionWithItsPassMark() {
		long audited = audit("training.module.published");
		TrainingModuleView published = this.fixtures.published(true, false);

		assertThat(published.status()).isEqualTo(TrainingModuleStatus.PUBLISHED);
		assertThat(published.currentVersion()).isEqualTo(1);
		assertThat(published.draftChangedSincePublication()).isFalse();
		assertThat(published.versions()).singleElement().satisfies(version -> {
			assertThat(version.version()).isEqualTo(1);
			assertThat(version.publishedAt()).isEqualTo(NOW);
			assertThat(version.publishedBy().staffId()).isEqualTo(TrainingFixtures.STAFF_ID);
		});
		TrainingModuleVersionView one = inEthiopia(() -> this.fixtures.library.version(published.id(), 1));
		// Q2: the market's illustrative pass mark is fixed into a version with a quiz.
		assertThat(one.passMarkPercent()).isEqualTo(80);
		assertThat(one.content()).isEqualTo(content(true, false));
		assertThat(audit("training.module.published")).isEqualTo(audited + 1);

		TrainingModuleContent changed = new TrainingModuleContent(texts("Test module changed"), null,
				List.of(TrainingFixtures.CATEGORY), List.of("en", "am"), false, 50, content(true, false).lessons(),
				content(true, false).quiz());
		TrainingModuleView redrafted = inEthiopia(
				() -> this.fixtures.library.replaceDraft(published.id(), published.lockVersion(), changed, STAFF));
		assertThat(redrafted.draftChangedSincePublication()).isTrue();
		assertThat(inEthiopia(() -> this.fixtures.library.version(published.id(), 1)).content())
			.isEqualTo(content(true, false));
		TrainingModuleView two = inEthiopia(
				() -> this.fixtures.library.publish(published.id(), redrafted.lockVersion(), "Test note", List.of(), STAFF));
		assertThat(two.currentVersion()).isEqualTo(2);
		assertThat(inEthiopia(() -> this.fixtures.library.version(published.id(), 2)).passMarkPercent()).isEqualTo(50);
		assertThat(history(published.id())).containsExactly("null>DRAFT", "DRAFT>PUBLISHED", "PUBLISHED>PUBLISHED");
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.library.version(published.id(), 3)))
			.isInstanceOf(TrainingModuleVersionNotFoundException.class);
	}

	@Test
	void aVersionWithoutAQuizHasNoPassMark() {
		TrainingModuleView published = this.fixtures.published(false, true);

		assertThat(inEthiopia(() -> this.fixtures.library.version(published.id(), 1)).passMarkPercent()).isNull();
	}

	@Test
	void retiringIsFinalAndAudited() {
		long audited = audit("training.module.retired");
		TrainingModuleView published = this.fixtures.published(true, false);

		TrainingModuleView retired = this.fixtures.retire(published.id());

		assertThat(retired.status()).isEqualTo(TrainingModuleStatus.RETIRED);
		assertThat(retired.retiredAt()).isEqualTo(NOW);
		assertThat(retired.retirementReason()).isEqualTo("Test reason");
		assertThat(retired.retiredBy().staffId()).isEqualTo(TrainingFixtures.STAFF_ID);
		assertThat(audit("training.module.retired")).isEqualTo(audited + 1);
		// The reason stays on the record, never in the AuditLog.
		assertThat(this.fixtures.jdbc.sql("select details::text from audit_log where target_id = :id")
			.param("id", published.id().toString())
			.query(String.class)
			.list()).noneMatch(details -> details.contains("Test reason"));
		assertThatThrownBy(() -> this.fixtures.retire(published.id())).isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> this.fixtures.republish(published.id()))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.library.replaceDraft(published.id(),
				retired.lockVersion(), content(true, false), STAFF)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThat(history(published.id())).containsExactly("null>DRAFT", "DRAFT>PUBLISHED", "PUBLISHED>RETIRED");
	}

	@Test
	void aDraftCanBeRetired() {
		TrainingModuleView draft = this.fixtures.draft(TrainingFixtures.uniqueCode("test-retire"), false);

		assertThat(this.fixtures.retire(draft.id()).status()).isEqualTo(TrainingModuleStatus.RETIRED);
	}

	@Test
	void theLibraryIsListedByCodeInPages() {
		TrainingModuleView b = this.fixtures.published("test-list-b", content(true, false));
		TrainingModuleView a = this.fixtures.draft("test-list-a", false);
		TrainingModuleView c = this.fixtures.published("test-list-c", content(true, false));
		this.fixtures.retire(c.id());

		TrainingModulePage first = inEthiopia(() -> this.fixtures.library.list(null, null, null, 2));
		TrainingModulePage second = inEthiopia(
				() -> this.fixtures.library.list(null, null, first.nextCursor(), 2));

		assertThat(first.items()).extracting(TrainingModuleSummaryView::code).containsExactly("test-list-a", "test-list-b");
		assertThat(second.items()).extracting(TrainingModuleSummaryView::code).containsExactly("test-list-c");
		assertThat(second.nextCursor()).isNull();
		assertThat(inEthiopia(() -> this.fixtures.library.list(Set.of(TrainingModuleStatus.PUBLISHED), null, null, 50))
			.items()).extracting(TrainingModuleSummaryView::id).containsExactly(b.id());
		assertThat(inEthiopia(() -> this.fixtures.library.list(null, "no-such-category", null, 50)).items()).isEmpty();
		assertThat(inEthiopia(() -> this.fixtures.library.list(null, TrainingFixtures.CATEGORY, null, 50)).items())
			.extracting(TrainingModuleSummaryView::id)
			.containsExactly(a.id(), b.id(), c.id());
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.library.list(null, null, "not a cursor", 50)))
			.isInstanceOf(TrainingInvalidCursorException.class);
	}

	@Test
	void aMarketSeesOnlyItsOwnModules() {
		TrainingModuleView published = this.fixtures.published(true, false);

		assertThat(MarketScope.call(UGANDA, () -> this.fixtures.library.list(null, null, null, 50)).items()).isEmpty();
		assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> this.fixtures.library.get(published.id())))
			.isInstanceOf(TrainingModuleNotFoundException.class);
	}

	@Test
	void theSettingsAreTheMarketsIllustrativeOnes() {
		TrainingSettingsView seeded = inEthiopia(() -> this.settings.current());

		// Q3 as the owner decided (3 retakes, then a 24-hour wait), Q14 (a 90-day grace period) and Q12
		// (Amharic and English for every required module), seeded for each market.
		assertThat(seeded).isEqualTo(new TrainingSettingsView(80, 3, 24, 336, true, 60, 90, List.of("am", "en"), true));
		TrainingSettingsView uganda = MarketScope.call(UGANDA, () -> this.settings.current());
		assertThat(uganda.illustrative()).isTrue();
		assertThat(uganda.quizRetakeLimit()).isEqualTo(3);
		assertThat(uganda.quizRetakeWaitHours()).isEqualTo(24);
		assertThat(uganda.certificationGraceDays()).isEqualTo(90);
		// Q12: the market's certification languages, each one of its languages.
		assertThat(uganda.certificationLanguages()).containsExactly("en");
	}

	private List<String> history(UUID moduleId) {
		return this.fixtures.jdbc.sql("""
				select coalesce(previous_status, 'null') || '>' || new_status from status_history
				where record_type = :type and record_id = :id order by record_seq
				""")
			.param("type", TrainingModuleLifecycle.RECORD_TYPE)
			.param("id", moduleId)
			.query(String.class)
			.list();
	}

	private long audit(String action) {
		return this.fixtures.count("audit_log", Map.of("action", action));
	}

}
