package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.ETHIOPIA;
import static com.homeservice.api.training.TrainingFixtures.SKILL;
import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.level;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderAccess;
import com.homeservice.api.provider.ProviderPipelineService;
import com.homeservice.api.provider.ProviderService;
import com.homeservice.api.provider.SkillEntry;
import com.homeservice.api.provider.StageOutcome;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.training.TrainingFixtures.Provider;

/**
 * The TRAINING stage of onboarding (training.yaml "MODULE OWNERSHIP", Q8, decided by the owner on
 * 2026-12-31: "automatic once the required modules and sign-offs are complete"): ticked by the
 * system once the provider holds a level of every skill on their record that has a certification
 * path, in the award's transaction, never over an outcome staff recorded. All names are fake; the
 * second skill is a test-only skill definition.
 */
@IntegrationTest
class TrainingStageIntegrationTest {

	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	/** A test-only second skill of the cleaning category, with one level. */
	static final String SECOND_SKILL = "test-window-cleaner";

	static final UUID SECOND_SKILL_ID = UUID.fromString("01a2b4f0-0000-7000-8000-0000000051a1");

	static final UUID SECOND_LEVEL_ID = UUID.fromString("01a2b4f0-0000-7000-8000-0000000051a2");

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	ProviderPipelineService pipeline;

	@Autowired
	ProviderService providerService;

	TrainingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new TrainingFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.fixtures.jdbc.sql("delete from provider_certification_level_names where certification_level_id = :id")
			.param("id", SECOND_LEVEL_ID)
			.update();
		this.fixtures.jdbc.sql("delete from provider_certification_levels where id = :id")
			.param("id", SECOND_LEVEL_ID)
			.update();
		this.fixtures.jdbc.sql("delete from provider_skill_definition_names where skill_definition_id = :id")
			.param("id", SECOND_SKILL_ID)
			.update();
		this.fixtures.jdbc.sql("delete from provider_skill_definitions where id = :id")
			.param("id", SECOND_SKILL_ID)
			.update();
		this.clock.useSystemTime();
	}

	@Test
	void theStageIsPassedOnceTheRequiredModulesAndSignOffsAreComplete() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		long audited = audited(provider.id());

		// The quiz alone is not the module: its practical sign-off is still missing.
		this.fixtures.pass(provider, module.id());
		assertThat(this.fixtures.awardsOf(provider.id())).isEmpty();
		assertThat(trainingStage(provider.id())).isEmpty();

		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);

		assertThat(trainingStage(provider.id())).contains("PASSED SYSTEM");
		assertThat(audited(provider.id())).isEqualTo(audited + 1);
		assertThat(inEthiopia(() -> this.fixtures.history.timeline(ETHIOPIA, "provider.stage",
				this.fixtures.jdbc
					.sql("select id from provider_stage_records where provider_id = :id and stage = 'TRAINING'")
					.param("id", provider.id())
					.query(UUID.class)
					.single())))
			.singleElement()
			.satisfies(entry -> assertThat(entry.newStatus()).isEqualTo("PASSED"));
	}

	@Test
	void theStageWaitsForEverySkillOnTheRecordThatHasAPath() {
		secondSkill();
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, first.id()));
		this.fixtures.path(SECOND_SKILL, level("level-1", null, second.id()));
		Provider provider = this.fixtures.provider();
		long lockVersion = inEthiopia(() -> this.providerService.get(provider.id(), ProviderAccess.BACKEND, STAFF))
			.lockVersion();
		inEthiopia(() -> this.pipeline.replaceSkills(provider.id(), lockVersion,
				List.of(new SkillEntry(SKILL, null), new SkillEntry(SECOND_SKILL, null)), null, STAFF,
				ProviderAccess.BACKEND));

		this.fixtures.pass(provider, first.id());
		assertThat(this.fixtures.awardsOf(provider.id())).hasSize(1);
		assertThat(trainingStage(provider.id())).isEmpty();

		this.fixtures.pass(provider, second.id());
		assertThat(trainingStage(provider.id())).contains("PASSED SYSTEM");
	}

	@Test
	void anOutcomeStaffRecordedIsLeftToStaff() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		long lockVersion = inEthiopia(() -> this.providerService.get(provider.id(), ProviderAccess.BACKEND, STAFF))
			.lockVersion();
		inEthiopia(() -> this.pipeline.recordStageOutcome(provider.id(), lockVersion, PipelineStage.TRAINING,
				StageOutcome.FAILED, null, "Test note", STAFF, ProviderAccess.BACKEND));

		this.fixtures.pass(provider, module.id());

		assertThat(this.fixtures.awardsOf(provider.id())).hasSize(1);
		assertThat(trainingStage(provider.id())).contains("FAILED STAFF");
	}

	/** The provider's TRAINING stage record, as "OUTCOME RECORDED_BY_TYPE". */
	private Optional<String> trainingStage(UUID providerId) {
		return this.fixtures.jdbc.sql("""
				select outcome || ' ' || recorded_by_type from provider_stage_records
				where provider_id = :id and stage = 'TRAINING'
				""").param("id", providerId).query(String.class).optional();
	}

	private long audited(UUID providerId) {
		return this.fixtures.count("audit_log",
				Map.of("action", "provider.stage.training-passed", "target_id", providerId.toString()));
	}

	private void secondSkill() {
		this.fixtures.jdbc.sql("""
				insert into provider_skill_definitions (id, market_id, code, category_code, sort_order, illustrative,
				    version, created_at, updated_at)
				values (:id, :market, :code, 'cleaning', 2, true, 0, now(), now())
				""").param("id", SECOND_SKILL_ID).param("market", ETHIOPIA).param("code", SECOND_SKILL).update();
		this.fixtures.jdbc.sql("""
				insert into provider_skill_definition_names (skill_definition_id, language_code, name, needs_review)
				values (:id, 'en', 'Test window cleaner', false), (:id, 'am', 'Test window cleaner (am)', true)
				""").param("id", SECOND_SKILL_ID).update();
		this.fixtures.jdbc.sql("""
				insert into provider_certification_levels (id, market_id, skill_definition_id, code, sort_order, version,
				    created_at, updated_at)
				values (:id, :market, :skill, 'level-1', 1, 0, now(), now())
				""").param("id", SECOND_LEVEL_ID).param("market", ETHIOPIA).param("skill", SECOND_SKILL_ID).update();
		this.fixtures.jdbc.sql("""
				insert into provider_certification_level_names (certification_level_id, language_code, name, needs_review)
				values (:id, 'en', 'Level 1', false), (:id, 'am', 'Level 1 (am)', true)
				""").param("id", SECOND_LEVEL_ID).update();
	}

}
