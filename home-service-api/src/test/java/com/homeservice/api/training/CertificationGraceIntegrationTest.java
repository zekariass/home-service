package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.CHECKER;
import static com.homeservice.api.training.TrainingFixtures.ETHIOPIA;
import static com.homeservice.api.training.TrainingFixtures.SKILL;
import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.eventually;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.level;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.training.TrainingFixtures.Provider;

/**
 * Path changes and retired modules (training.yaml "PATH CHANGES AND RETIRED MODULES", Q14, decided
 * by the owner on 2026-12-31): existing certifications stay valid; a change that adds a module to
 * an awarded level gives the provider the market's grace period (90 days seeded, ILLUSTRATIVE) to
 * complete it, after which the level expires; a retired module leaves certifications valid. All
 * names and paths are fake.
 */
@IntegrationTest
class CertificationGraceIntegrationTest {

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
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aChangeThatAddsAModuleKeepsTheLevelForTheGracePeriodThenExpiresIt() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView added = this.fixtures.published(true, false);
		path(SKILL, level("level-1", null, first.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		CertificationAwardView award = this.fixtures.awardsOf(provider.id()).getFirst();

		CertificationPathView changed = path(SKILL, level("level-1", null, first.id(), added.id()));

		// Still valid, with a deadline the market's grace period away.
		assertThat(status(award.id())).isEqualTo(CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
		Timer grace = graceTimer(award.id());
		assertThat(grace.dueAt()).isEqualTo(NOW.plus(Duration.ofDays(90)));
		assertThat(grace.status()).isEqualTo(TimerStatus.SCHEDULED);
		assertThat(grace.idempotencyKey())
			.isEqualTo(CertificationGrace.ACTION + ":" + award.id() + ":" + changed.pathVersion());
		assertThat(CertificationGrace.modules(grace)).containsExactly(added.id());
		assertThat(this.fixtures.jdbc.sql("""
				select details::text from audit_log where action = :action and details ->> 'pathVersion' = :version
				and target_id = (select id::text from training_certification_paths where skill_code = :skill)
				""")
			.param("action", CertificationPathService.REPLACED_ACTION)
			.param("version", Integer.toString(changed.pathVersion()))
			.param("skill", SKILL)
			.query(String.class)
			.single()).contains("\"gracePeriods\":1");

		// Before the deadline the table refuses (the timer is retried) and nothing changes.
		this.clock.fixAt(grace.dueAt().minusSeconds(1));
		assertThatThrownBy(() -> this.fixtures.fire(grace)).isInstanceOf(TrainingStateConflictException.class);
		assertThat(status(award.id())).isEqualTo(CertificationAwardStatus.ACTIVE);

		this.clock.fixAt(grace.dueAt());
		this.fixtures.fire(grace);

		assertThat(status(award.id())).isEqualTo(CertificationAwardStatus.EXPIRED);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		assertThat(inEthiopia(() -> this.fixtures.history.timeline(ETHIOPIA, CertificationAwardLifecycle.RECORD_TYPE,
				award.id())))
			.last()
			.satisfies(entry -> {
				assertThat(entry.newStatus()).isEqualTo("EXPIRED");
				assertThat(entry.event()).isEqualTo("GRACE_END");
			});
		assertThat(this.fixtures.count("audit_log",
				Map.of("action", CertificationAwards.GRACE_ENDED_ACTION, "target_id", award.id().toString())))
			.isEqualTo(1);
		// Fired again (at least once delivery): nothing more.
		this.fixtures.fire(grace);
		assertThat(this.fixtures.count("audit_log",
				Map.of("action", CertificationAwards.GRACE_ENDED_ACTION, "target_id", award.id().toString())))
			.isEqualTo(1);
	}

	@Test
	void completingTheAddedModuleInTimeKeepsTheLevel() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView added = this.fixtures.published(true, false);
		path(SKILL, level("level-1", null, first.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		CertificationAwardView award = this.fixtures.awardsOf(provider.id()).getFirst();
		path(SKILL, level("level-1", null, first.id(), added.id()));
		Timer grace = graceTimer(award.id());

		this.fixtures.pass(provider, added.id());
		this.clock.fixAt(grace.dueAt());
		this.fixtures.fire(grace);

		assertThat(status(award.id())).isEqualTo(CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	@Test
	void aModuleTheProviderCompletedAlreadyNeedsNoGracePeriodAndDroppingItEndsNone() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView added = this.fixtures.published(true, false);
		path(SKILL, level("level-1", null, first.id()));
		Provider done = this.fixtures.provider();
		this.fixtures.pass(done, first.id());
		this.fixtures.pass(done, added.id());
		Provider other = this.fixtures.provider();
		this.fixtures.pass(other, first.id());
		CertificationAwardView doneAward = this.fixtures.awardsOf(done.id()).getFirst();
		CertificationAwardView otherAward = this.fixtures.awardsOf(other.id()).getFirst();

		path(SKILL, level("level-1", null, first.id(), added.id()));
		assertThat(graceTimers(doneAward.id())).isEmpty();
		Timer grace = graceTimer(otherAward.id());

		// The module is dropped from the path again before the deadline: it no longer counts.
		path(SKILL, level("level-1", null, first.id()));
		this.clock.fixAt(grace.dueAt());
		this.fixtures.fire(grace);

		assertThat(status(otherAward.id())).isEqualTo(CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(other.id(), SKILL)).isEqualTo("level-1");
	}

	@Test
	void aRetiredModuleLeavesCertificationsValid() {
		TrainingModuleView retiring = this.fixtures.published(true, false);
		TrainingModuleView replacement = this.fixtures.published(true, false);
		path(SKILL, level("level-1", null, retiring.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, retiring.id());
		CertificationAwardView award = this.fixtures.awardsOf(provider.id()).getFirst();

		// The module is taken off the path, replaced by another, and retired.
		path(SKILL, level("level-1", null, replacement.id()));
		this.fixtures.retire(retiring.id());

		assertThat(status(award.id())).isEqualTo(CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
		// Only the replacement, which the provider has not taken, has a deadline.
		assertThat(CertificationGrace.modules(graceTimer(award.id()))).containsExactly(replacement.id());
	}

	@Test
	void aChangeThatNeedsAGracePeriodIsRefusedWhileTheMarketHasNone() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView added = this.fixtures.published(true, false);
		path(SKILL, level("level-1", null, first.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		CertificationAwardView award = this.fixtures.awardsOf(provider.id()).getFirst();
		// Restored by deleteCreated.
		this.fixtures.jdbc.sql("update training_settings set certification_grace_days = null where market_id = :market")
			.param("market", ETHIOPIA)
			.update();
		int version = this.fixtures.pathOf(SKILL).pathVersion();
		CertificationPathChangeView change = inEthiopia(() -> this.fixtures.paths.propose(SKILL, version,
				List.of(level("level-1", null, first.id(), added.id())), null, STAFF));

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.approve(change.id(), CHECKER)))
			.isInstanceOf(TrainingStateConflictException.class);

		assertThat(this.fixtures.statusOf("training_certification_path_changes", change.id()))
			.isEqualTo("PENDING_APPROVAL");
		assertThat(this.fixtures.pathOf(SKILL).pathVersion()).isEqualTo(version);
		assertThat(graceTimers(award.id())).isEmpty();
		// A change that needs no grace period is still applied.
		inEthiopia(() -> this.fixtures.paths.reject(change.id(), "Test reason", CHECKER));
		assertThat(path(SKILL, level("level-2", null, added.id())).pathVersion()).isEqualTo(version + 1);
	}

	/**
	 * Changes the path (STAFF proposes, CHECKER approves) and waits until the path listener has
	 * evaluated the providers, which holds their locks.
	 */
	private CertificationPathView path(String skillCode, CertificationPathLevelInput... levels) {
		long before = processed();
		CertificationPathView path = this.fixtures.path(skillCode, levels);
		eventually(() -> processed() > before);
		return path;
	}

	private long processed() {
		return this.fixtures.jdbc.sql("select count(*) from shared_processed_event where consumer = :consumer")
			.param("consumer", CertificationPathListener.CONSUMER)
			.query(Long.class)
			.single();
	}

	private CertificationAwardStatus status(UUID awardId) {
		return CertificationAwardStatus.valueOf(this.fixtures.statusOf("training_certification_awards", awardId));
	}

	private List<Timer> graceTimers(UUID awardId) {
		return inEthiopia(() -> this.fixtures.timers.findByTarget(CertificationGrace.target(awardId)))
			.stream()
			.filter(timer -> timer.action().equals(CertificationGrace.ACTION))
			.toList();
	}

	private Timer graceTimer(UUID awardId) {
		List<Timer> timers = graceTimers(awardId);
		assertThat(timers).hasSize(1);
		return timers.getFirst();
	}

}
