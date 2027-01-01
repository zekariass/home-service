package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.ETHIOPIA;
import static com.homeservice.api.training.TrainingFixtures.SKILL;
import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.eventually;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.level;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.provider.ProviderAccess;
import com.homeservice.api.provider.ProviderPipelineService;
import com.homeservice.api.provider.ProviderService;
import com.homeservice.api.provider.SkillEntry;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.training.TrainingFixtures.Provider;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;

/**
 * Certification paths and awards (training.yaml "COMPLETIONS, CERTIFICATION PATHS AND AWARDS"):
 * passing a level's modules awards it and raises the provider's level for the skill in the
 * provider record, which assignment and the pay book read; revocations and expiries
 * lower the level to the remaining ACTIVE awards, never raise it; a level taken away is not
 * given back on old evidence.
 * Paths are validated, versioned and audited, and a path change awards providers asynchronously.
 * All names and texts are fake; the paths and validities are ILLUSTRATIVE.
 */
@IntegrationTest
class CertificationIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	CertificationAwards engine;

	@Autowired
	ProviderTrainingLocks locks;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	ProviderPipelineService pipeline;

	@Autowired
	ProviderService providerService;

	@Autowired
	MyCertificationService myCertifications;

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
	void passingALevelsModulesAwardsItAndRaisesTheProvidersLevel() {
		TrainingModuleView module = this.fixtures.published(true, false);
		CertificationPathView path = this.fixtures.path(SKILL, level("level-1", null, module.id()));
		Provider provider = this.fixtures.provider();
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();

		this.fixtures.pass(provider, module.id());

		assertThat(this.fixtures.awardsOf(provider.id())).singleElement().satisfies(award -> {
			assertThat(award.skillCode()).isEqualTo(SKILL);
			assertThat(award.levelCode()).isEqualTo("level-1");
			assertThat(award.status()).isEqualTo(CertificationAwardStatus.ACTIVE);
			assertThat(award.pathVersion()).isEqualTo(path.pathVersion()).isEqualTo(1);
			assertThat(award.appliedToProviderRecord()).isTrue();
			assertThat(award.awardedAt()).isEqualTo(NOW);
			assertThat(award.expiresOn()).isNull();
			assertThat(award.completionIds()).singleElement()
				.isEqualTo(this.fixtures.jdbc.sql("select id from training_completions where provider_id = :provider")
					.param("provider", provider.id())
					.query(UUID.class)
					.single());
			assertThat(this.fixtures.expiryTimersOf(award.id())).isEmpty();
			assertThat(inEthiopia(() -> this.fixtures.history.timeline(ETHIOPIA, CertificationAwardLifecycle.RECORD_TYPE,
					award.id())))
				.singleElement()
				.satisfies(entry -> assertThat(entry.newStatus()).isEqualTo("ACTIVE"));
			assertThat(audited(CertificationAwards.AWARDED_ACTION, award.id())).isEqualTo(1);
		});
		// The provider record's level, which assignment's candidate search and the pay book's
		// certificationLevels conditions read from the next assignment on.
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
		assertThat(audited("provider.skills.training-level-applied", provider.id())).isEqualTo(1);
	}

	@Test
	void levelsAreCumulativeAndAnAwardNeverLowersALevel() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, first.id()), level("level-2", null, second.id()));
		Provider provider = this.fixtures.provider();

		this.fixtures.pass(provider, second.id());
		assertThat(this.fixtures.awardsOf(provider.id())).isEmpty();
		this.fixtures.pass(provider, first.id());

		List<CertificationAwardView> awards = this.fixtures.awardsOf(provider.id());
		assertThat(awards).extracting(CertificationAwardView::levelCode).containsExactlyInAnyOrder("level-1", "level-2");
		assertThat(awards).filteredOn(award -> award.levelCode().equals("level-2"))
			.singleElement()
			.satisfies(award -> {
				assertThat(award.appliedToProviderRecord()).isTrue();
				assertThat(award.completionIds()).hasSize(2);
			});
		assertThat(awards).filteredOn(award -> award.levelCode().equals("level-1"))
			.singleElement()
			.satisfies(award -> assertThat(award.appliedToProviderRecord()).isFalse());
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-2");

		// Staff set a higher level directly (Q7): an award never lowers it.
		Provider higher = this.fixtures.provider();
		long lockVersion = inEthiopia(() -> this.providerService.get(higher.id(), ProviderAccess.BACKEND, STAFF))
			.lockVersion();
		inEthiopia(() -> this.pipeline.replaceSkills(higher.id(), lockVersion, List.of(new SkillEntry(SKILL, "level-3")),
				null, STAFF, ProviderAccess.BACKEND));
		this.fixtures.pass(higher, first.id());
		assertThat(this.fixtures.awardsOf(higher.id())).singleElement()
			.satisfies(award -> assertThat(award.appliedToProviderRecord()).isFalse());
		assertThat(this.fixtures.levelOf(higher.id(), SKILL)).isEqualTo("level-3");
	}

	@Test
	void aLevelWithoutModulesIsSkippedAndAnUnmetLevelStopsTheLadder() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView third = this.fixtures.published(true, false);
		TrainingModuleView unpassed = this.fixtures.published(true, false);
		// level-2 has no modules: never awarded by training, and no obstacle to level-3.
		this.fixtures.path(SKILL, level("level-1", null, first.id()), level("level-3", null, third.id(), unpassed.id()));
		Provider provider = this.fixtures.provider();

		this.fixtures.pass(provider, first.id());
		this.fixtures.pass(provider, third.id());

		assertThat(this.fixtures.awardsOf(provider.id())).extracting(CertificationAwardView::levelCode)
			.containsExactly("level-1");
		this.fixtures.pass(provider, unpassed.id());
		assertThat(this.fixtures.awardsOf(provider.id())).extracting(CertificationAwardView::levelCode)
			.containsExactlyInAnyOrder("level-1", "level-3");
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-3");
	}

	@Test
	void revokingSetsTheLevelFromTheRemainingAwardsAndIsNotUndoneOnTheSameCompletions() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", 12, first.id()), level("level-2", null, second.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		this.fixtures.pass(provider, second.id());
		CertificationAwardView levelOne = award(provider, "level-1");
		CertificationAwardView levelTwo = award(provider, "level-2");

		CertificationAwardView revoked = inEthiopia(
				() -> this.fixtures.awards.revoke(levelTwo.id(), "Test reason two", STAFF));

		assertThat(revoked.status()).isEqualTo(CertificationAwardStatus.REVOKED);
		assertThat(revoked.endedAt()).isEqualTo(NOW);
		assertThat(revoked.endedBy()).isEqualTo(TrainingActorView.staff(TrainingFixtures.STAFF_ID));
		assertThat(revoked.endReason()).isEqualTo("Test reason two");
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
		assertThat(audited(CertificationAwards.REVOKED_ACTION, levelTwo.id())).isEqualTo(1);
		assertThat(this.fixtures.jdbc.sql("select details::text from audit_log where target_id = :id and action = :action")
			.param("id", levelTwo.id().toString())
			.param("action", CertificationAwards.REVOKED_ACTION)
			.query(String.class)
			.single()).doesNotContain("Test reason");

		inEthiopia(() -> this.fixtures.awards.revoke(levelOne.id(), "Test reason one", STAFF));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		// Its expiry timer is no longer needed.
		assertThat(this.fixtures.expiryTimersOf(levelOne.id())).singleElement()
			.satisfies(timer -> assertThat(timer.status()).isEqualTo(TimerStatus.CANCELLED));

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.awards.revoke(levelOne.id(), "Test reason", STAFF)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.awards.revoke(UuidV7.next(), "Test reason", STAFF)))
			.isInstanceOf(CertificationAwardNotFoundException.class);

		// Evaluated again (as after a new completion or a path change): not given back on the same
		// completions, and nothing above it either.
		assertThat(evaluate(provider.id())).isEmpty();
		assertThat(this.fixtures.awardsOf(provider.id())).hasSize(2)
			.allSatisfy(award -> assertThat(award.status()).isEqualTo(CertificationAwardStatus.REVOKED));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
	}

	@Test
	void aRevokedLevelIsNotGivenBackWhenAPathChangeDropsOneOfItsModules() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, first.id(), second.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		this.fixtures.pass(provider, second.id());
		inEthiopia(() -> this.fixtures.awards.revoke(award(provider, "level-1").id(), "Test reason", STAFF));

		// The evidence is now a subset of what the revoked award rested on: still not given back.
		pathChange(() -> this.fixtures.path(SKILL, level("level-1", null, first.id())));

		assertThat(this.fixtures.awardsOf(provider.id())).singleElement()
			.satisfies(award -> assertThat(award.status()).isEqualTo(CertificationAwardStatus.REVOKED));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		assertThat(evaluate(provider.id())).isEmpty();
	}

	@Test
	void aRevokedLevelIsNotGivenBackWhenAPathChangeAddsAModuleCompletedBeforeTheRevocation() {
		TrainingModuleView earlier = this.fixtures.published(true, false);
		TrainingModuleView onPath = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-2", null, onPath.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, earlier.id());
		this.fixtures.pass(provider, onPath.id());
		inEthiopia(() -> this.fixtures.awards.revoke(award(provider, "level-2").id(), "Test reason", STAFF));

		// The evidence is now a superset, with a completion older than the revocation.
		this.clock.fixAt(NOW.plusSeconds(3600));
		pathChange(() -> this.fixtures.path(SKILL, level("level-2", null, onPath.id(), earlier.id())));

		assertThat(this.fixtures.awardsOf(provider.id())).singleElement()
			.satisfies(award -> assertThat(award.status()).isEqualTo(CertificationAwardStatus.REVOKED));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
	}

	@Test
	void aRevokedLevelIsGivenBackOnlyOnACompletionNewerThanTheRevocation() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView later = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, first.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		inEthiopia(() -> this.fixtures.awards.revoke(award(provider, "level-1").id(), "Test reason", STAFF));

		// A module completed after the revocation, then required: new evidence earns the level again.
		this.clock.fixAt(NOW.plusSeconds(3600));
		this.fixtures.pass(provider, later.id());
		pathChange(() -> this.fixtures.path(SKILL, level("level-1", null, first.id(), later.id())));

		assertThat(this.fixtures.awardsOf(provider.id())).extracting(CertificationAwardView::status)
			.containsExactlyInAnyOrder(CertificationAwardStatus.REVOKED, CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	@Test
	void anEndedAwardNeverRaisesALevelThatStaffLowered() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, first.id()), level("level-2", null, second.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		this.fixtures.pass(provider, second.id());
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-2");
		long lockVersion = inEthiopia(() -> this.providerService.get(provider.id(), ProviderAccess.BACKEND, STAFF))
			.lockVersion();
		inEthiopia(() -> this.pipeline.replaceSkills(provider.id(), lockVersion, List.of(new SkillEntry(SKILL, "level-1")),
				null, STAFF, ProviderAccess.BACKEND));

		inEthiopia(() -> this.fixtures.awards.revoke(award(provider, "level-1").id(), "Test reason", STAFF));

		// The remaining ACTIVE level-2 award does not raise the level staff lowered to level-1.
		assertThat(award(provider, "level-2").status()).isEqualTo(CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");

		inEthiopia(() -> this.fixtures.awards.revoke(award(provider, "level-2").id(), "Test reason", STAFF));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
	}

	@Test
	void aPathChangeAwardsNoProviderWhoseRecordIsClosed() {
		TrainingModuleView module = this.fixtures.published(true, false);
		Provider closed = this.fixtures.provider();
		this.fixtures.pass(closed, module.id());
		this.fixtures.jdbc.sql("update providers set status = 'APPLICATION_CLOSED' where id = :id")
			.param("id", closed.id())
			.update();
		Provider open = this.fixtures.provider();
		this.fixtures.pass(open, module.id());

		pathChange(() -> this.fixtures.path(SKILL, level("level-1", null, module.id())));

		assertThat(this.fixtures.awardsOf(open.id())).singleElement()
			.satisfies(award -> assertThat(award.status()).isEqualTo(CertificationAwardStatus.ACTIVE));
		assertThat(this.fixtures.awardsOf(closed.id())).isEmpty();
	}

	@Test
	void anAwardWithAValidityExpiresAtTheStartOfTheDayAfterItsLastDay() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", 6, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		CertificationAwardView award = award(provider, "level-1");

		// Valid to 9 July 2027 in Addis Ababa (UTC+3): expired from 00:00 on 10 July, 21:00 UTC on 9 July.
		assertThat(award.expiresOn()).isEqualTo(LocalDate.of(2027, 7, 9));
		Timer timer = this.fixtures.expiryTimersOf(award.id()).getFirst();
		Instant due = Instant.parse("2027-07-09T21:00:00Z");
		assertThat(timer.dueAt()).isEqualTo(due);

		this.clock.fixAt(due.minusSeconds(1));
		assertThatThrownBy(() -> this.fixtures.fire(timer)).isInstanceOf(TrainingStateConflictException.class);
		assertThat(award(provider, "level-1").status()).isEqualTo(CertificationAwardStatus.ACTIVE);

		this.clock.fixAt(due);
		this.fixtures.fire(timer);

		CertificationAwardView expired = award(provider, "level-1");
		assertThat(expired.status()).isEqualTo(CertificationAwardStatus.EXPIRED);
		assertThat(expired.endedAt()).isEqualTo(due);
		assertThat(expired.endedBy()).isEqualTo(new TrainingActorView(TrainingActorView.Type.SYSTEM, null));
		assertThat(expired.endReason()).isNull();
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		assertThat(audited(CertificationAwards.EXPIRED_ACTION, award.id())).isEqualTo(1);
		// Firing again leaves it alone, and the same completion does not earn it back.
		this.fixtures.fire(timer);
		assertThat(evaluate(provider.id())).isEmpty();
	}

	/** Q6, decided: an expired level is earned back by a refresher, a newer pass. */
	@Test
	void aRefresherPassAfterTheExpiryEarnsTheLevelAgain() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", 12, module.id()));
		Provider provider = this.fixtures.provider();
		// Three failures first (Q3's seeded limit leaves one more attempt): the pass ends the count.
		for (int attempt = 0; attempt < 3; attempt++) {
			this.fixtures.submit(provider, this.fixtures.issue(provider, module.id(), 1).attemptId(),
					TrainingFixtures.FAILING);
		}
		this.fixtures.pass(provider, module.id());
		CertificationAwardView first = award(provider, "level-1");
		UUID firstCompletion = completionOf(provider, module.id());
		assertThat(progress(provider, module.id()).refresherDue()).isNull();
		// Before the expiry the passed quiz is not issued again.
		assertThatThrownBy(() -> this.fixtures.issue(provider, module.id(), 1))
			.isInstanceOf(TrainingStateConflictException.class);

		Timer timer = this.fixtures.expiryTimersOf(first.id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		this.fixtures.fire(timer);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		assertThat(progress(provider, module.id()).refresherDue()).isTrue();

		// The refresher: a failed try changes nothing, a pass replaces the completion and awards again.
		Instant refresherAt = timer.dueAt().plusSeconds(3600);
		this.clock.fixAt(refresherAt);
		this.fixtures.submit(provider, this.fixtures.issue(provider, module.id(), 1).attemptId(),
				TrainingFixtures.FAILING);
		assertThat(this.fixtures.statusOf("training_completions", firstCompletion)).isEqualTo("COMPLETED");
		this.fixtures.pass(provider, module.id());

		assertThat(this.fixtures.statusOf("training_completions", firstCompletion)).isEqualTo("WITHDRAWN");
		UUID refreshed = completionOf(provider, module.id());
		assertThat(refreshed).isNotEqualTo(firstCompletion);
		assertThat(this.fixtures.jdbc.sql("select completed_at from training_completions where id = :id")
			.param("id", refreshed)
			.query(Instant.class)
			.single()).isEqualTo(refresherAt);
		assertThat(this.fixtures.awardsOf(provider.id()))
			.anyMatch(award -> award.status() == CertificationAwardStatus.ACTIVE && !award.id().equals(first.id()));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
		assertThat(progress(provider, module.id()).refresherDue()).isNull();
	}

	/** Q6 with Q7: a revoked level is not a refresher; the quiz stays closed and a new sign-off earns nothing. */
	@Test
	void aRevokedLevelIsNotDueForARefresher() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.fixtures.path(SKILL, level("level-1", 12, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		CertificationAwardView award = award(provider, "level-1");
		this.clock.fixAt(NOW.plusSeconds(3600));
		inEthiopia(() -> this.fixtures.awards.revoke(award.id(), "Test reason", STAFF));

		this.clock.fixAt(NOW.plusSeconds(7200));
		assertThat(progress(provider, module.id()).refresherDue()).isNull();
		assertThatThrownBy(() -> this.fixtures.issue(provider, module.id(), 1))
			.isInstanceOf(TrainingStateConflictException.class);
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		assertThat(this.fixtures.awardsOf(provider.id()))
			.noneMatch(found -> found.status() == CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
	}

	/** Q6: a module without a quiz is refreshed by a trainer's new COMPETENT sign-off. */
	@Test
	void aNewSignOffAfterTheExpiryRefreshesAModuleWithoutAQuiz() {
		TrainingModuleView module = this.fixtures.published(false, true);
		this.fixtures.path(SKILL, level("level-1", 12, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		Timer timer = this.fixtures.expiryTimersOf(award(provider, "level-1").id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		this.fixtures.fire(timer);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();

		this.clock.fixAt(timer.dueAt().plusSeconds(60));
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);

		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	/**
	 * Q6: evidence from before the expiry is no refresher. A failed refresher try with a second sign-off
	 * recorded before the expiry leaves the completion alone, so the level stays refreshable.
	 */
	@Test
	void evidenceFromBeforeTheExpiryLeavesTheLevelRefreshable() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.fixtures.path(SKILL, level("level-1", 12, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		this.clock.fixAt(NOW.plusSeconds(60));
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		this.clock.fixAt(NOW.plusSeconds(120));
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		UUID firstCompletion = completionOf(provider, module.id());
		Timer timer = this.fixtures.expiryTimersOf(award(provider, "level-1").id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		this.fixtures.fire(timer);

		this.clock.fixAt(timer.dueAt().plusSeconds(3600));
		this.fixtures.submit(provider, this.fixtures.issue(provider, module.id(), 1).attemptId(),
				TrainingFixtures.FAILING);

		assertThat(this.fixtures.statusOf("training_completions", firstCompletion)).isEqualTo("COMPLETED");
		assertThat(progress(provider, module.id()).refresherDue()).isTrue();
		this.clock.fixAt(timer.dueAt().plusSeconds(7200));
		this.fixtures.pass(provider, module.id());
		assertThat(this.fixtures.statusOf("training_completions", firstCompletion)).isEqualTo("WITHDRAWN");
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	/**
	 * Q6 with Q7: a completion that a revoked award rests on is not due for a refresher, even when
	 * another level on it expired, so a refresher never gives back the revoked level.
	 */
	@Test
	void anExpiredLevelIsNotRefreshedWhileARevokedLevelRestsOnTheSameCompletion() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", 12, first.id()), level("level-2", null, second.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, first.id());
		this.fixtures.pass(provider, second.id());
		CertificationAwardView levelTwo = award(provider, "level-2");
		this.clock.fixAt(NOW.plusSeconds(3600));
		inEthiopia(() -> this.fixtures.awards.revoke(levelTwo.id(), "Test reason", STAFF));
		Timer timer = this.fixtures.expiryTimersOf(award(provider, "level-1").id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		this.fixtures.fire(timer);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();

		this.clock.fixAt(timer.dueAt().plusSeconds(3600));
		assertThat(progress(provider, first.id()).refresherDue()).isNull();
		assertThatThrownBy(() -> this.fixtures.issue(provider, first.id(), 1))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThat(this.fixtures.awardsOf(provider.id()))
			.noneMatch(found -> found.status() == CertificationAwardStatus.ACTIVE);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
	}

	/**
	 * Q6 placeholder (OPEN-QUESTION): an expired level comes back only when every module it rests on
	 * is refreshed. Two expired levels on one completion end at E1 and E2: a sign-off between them is
	 * no refresher after E2, a refresher of the lower module gives back the lower level only, and
	 * refreshing the upper module as well gives back the upper one.
	 */
	@Test
	void aRefresherOfTheLowerModuleGivesBackOnlyTheLowerLevel() {
		TrainingModuleView a = this.fixtures.published(true, true);
		TrainingModuleView b = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", 12, a.id()), level("level-2", 12, b.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, a.id());
		this.fixtures.signOff(provider, a.id(), SignOffOutcome.COMPETENT);
		this.fixtures.pass(provider, b.id());
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-2");
		UUID firstA = completionOf(provider, a.id());
		UUID firstB = completionOf(provider, b.id());
		Timer one = this.fixtures.expiryTimersOf(award(provider, "level-1").id()).getFirst();
		Timer two = this.fixtures.expiryTimersOf(award(provider, "level-2").id()).getFirst();
		Instant e1 = one.dueAt();
		Instant e2 = two.dueAt().plusSeconds(3600);
		this.clock.fixAt(e1);
		this.fixtures.fire(one);
		this.clock.fixAt(e1.plusSeconds(1800));
		this.fixtures.signOff(provider, a.id(), SignOffOutcome.COMPETENT);
		this.clock.fixAt(e2);
		this.fixtures.fire(two);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();

		// The sign-off between E1 and E2 is older than the latest expiry: no refresher.
		this.clock.fixAt(e2.plusSeconds(600));
		this.fixtures.submit(provider, this.fixtures.issue(provider, a.id(), 1).attemptId(), TrainingFixtures.FAILING);
		assertThat(completionOf(provider, a.id())).isEqualTo(firstA);
		assertThat(progress(provider, a.id()).refresherDue()).isTrue();

		this.clock.fixAt(e2.plusSeconds(1200));
		this.fixtures.pass(provider, a.id());
		assertThat(completionOf(provider, a.id())).isNotEqualTo(firstA);
		assertThat(completionOf(provider, b.id())).isEqualTo(firstB);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
		assertThat(progress(provider, b.id()).refresherDue()).isTrue();

		this.clock.fixAt(e2.plusSeconds(1800));
		this.fixtures.pass(provider, b.id());
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-2");
	}

	/** Q6 placeholder (OPEN-QUESTION): a level of two modules comes back only when both are refreshed. */
	@Test
	void anExpiredLevelOfTwoModulesComesBackOnlyWhenBothAreRefreshed() {
		TrainingModuleView a = this.fixtures.published(true, false);
		TrainingModuleView b = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", 12, a.id(), b.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, a.id());
		this.fixtures.pass(provider, b.id());
		UUID firstB = completionOf(provider, b.id());
		Timer timer = this.fixtures.expiryTimersOf(award(provider, "level-1").id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		this.fixtures.fire(timer);

		this.clock.fixAt(timer.dueAt().plusSeconds(600));
		this.fixtures.pass(provider, a.id());
		assertThat(completionOf(provider, b.id())).isEqualTo(firstB);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		assertThat(progress(provider, b.id()).refresherDue()).isTrue();

		this.clock.fixAt(timer.dueAt().plusSeconds(1200));
		this.fixtures.pass(provider, b.id());
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	/** Q6: evidence exactly at the expiry is no refresher and leaves the module due; a second later it is. */
	@Test
	void evidenceExactlyAtTheExpiryIsNoRefresher() {
		TrainingModuleView module = this.fixtures.published(false, true);
		this.fixtures.path(SKILL, level("level-1", 12, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		UUID first = completionOf(provider, module.id());
		Timer timer = this.fixtures.expiryTimersOf(award(provider, "level-1").id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		this.fixtures.fire(timer);
		assertThat(award(provider, "level-1").endedAt()).isEqualTo(timer.dueAt());

		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		assertThat(completionOf(provider, module.id())).isEqualTo(first);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		assertThat(progress(provider, module.id()).refresherDue()).isTrue();

		this.clock.fixAt(timer.dueAt().plusSeconds(1));
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		assertThat(completionOf(provider, module.id())).isNotEqualTo(first);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	/**
	 * Q6 placeholder (OPEN-QUESTION): for a refresher the latest sign-off must be COMPETENT, so a
	 * NOT_YET_COMPETENT one at the refresher holds the level even after a new pass.
	 */
	@Test
	void aNotYetCompetentSignOffAtTheRefresherHoldsTheLevel() {
		TrainingModuleView module = this.fixtures.published(true, true);
		this.fixtures.path(SKILL, level("level-1", 12, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		UUID first = completionOf(provider, module.id());
		Timer timer = this.fixtures.expiryTimersOf(award(provider, "level-1").id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		this.fixtures.fire(timer);

		this.clock.fixAt(timer.dueAt().plusSeconds(600));
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.NOT_YET_COMPETENT);
		this.clock.fixAt(timer.dueAt().plusSeconds(1200));
		this.fixtures.pass(provider, module.id());
		assertThat(completionOf(provider, module.id())).isEqualTo(first);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isNull();
		assertThat(progress(provider, module.id()).refresherDue()).isTrue();

		this.clock.fixAt(timer.dueAt().plusSeconds(1800));
		this.fixtures.signOff(provider, module.id(), SignOffOutcome.COMPETENT);
		assertThat(completionOf(provider, module.id())).isNotEqualTo(first);
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	private UUID completionOf(Provider provider, UUID moduleId) {
		return this.fixtures.jdbc
			.sql("select id from training_completions where provider_id = :provider and module_id = :module "
					+ "and status = 'COMPLETED'")
			.param("provider", provider.id())
			.param("module", moduleId)
			.query(UUID.class)
			.single();
	}

	private MyTrainingProgressView progress(Provider provider, UUID moduleId) {
		return inEthiopia(() -> this.fixtures.my.module(provider.account(), moduleId, null)).progress();
	}

	@Test
	void theExpiryTimerGivesWayToARequestHoldingTheProviderAndRetriesLater() throws Exception {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", 1, module.id()));
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		CertificationAwardView award = award(provider, "level-1");
		Timer timer = this.fixtures.expiryTimersOf(award.id()).getFirst();
		this.clock.fixAt(timer.dueAt());
		TransactionTemplate transactions = new TransactionTemplate(this.transactionManager);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> holder = pool.submit(() -> inEthiopia(() -> transactions.execute(status -> {
				this.locks.lock(provider.id());
				locked.countDown();
				await(release);
				return null;
			})));
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

			Future<?> expiry = pool.submit(() -> {
				this.fixtures.fire(timer);
				return null;
			});

			assertThatThrownBy(() -> expiry.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.hasCauseInstanceOf(CannotAcquireLockException.class);
			assertThat(award(provider, "level-1").status()).isEqualTo(CertificationAwardStatus.ACTIVE);
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			pool.shutdownNow();
		}

		this.fixtures.fire(timer);
		assertThat(award(provider, "level-1").status()).isEqualTo(CertificationAwardStatus.EXPIRED);
	}

	@Test
	void aPathChangeAwardsTheProvidersWhoseCompletionsNowMeetIt() {
		TrainingModuleView module = this.fixtures.published(true, false);
		Provider provider = this.fixtures.provider();
		this.fixtures.pass(provider, module.id());
		assertThat(this.fixtures.awardsOf(provider.id())).isEmpty();

		this.fixtures.path(SKILL, level("level-1", null, module.id()));

		eventually(() -> !this.fixtures.awardsOf(provider.id()).isEmpty());
		assertThat(this.fixtures.awardsOf(provider.id())).singleElement()
			.satisfies(award -> assertThat(award.levelCode()).isEqualTo("level-1"));
		assertThat(this.fixtures.levelOf(provider.id(), SKILL)).isEqualTo("level-1");
	}

	@Test
	void aPathIsValidatedVersionedAndAudited() {
		TrainingModuleView published = this.fixtures.published(true, false);
		TrainingModuleView draft = this.fixtures.draft(TrainingFixtures.uniqueCode("test-draft"), false);
		TrainingModuleView retired = this.fixtures.retire(this.fixtures.published(true, false).id());

		CertificationPathView unset = this.fixtures.pathOf(SKILL);
		assertThat(unset.pathVersion()).isZero();
		assertThat(unset.lockVersion()).isZero();
		assertThat(unset.illustrative()).isTrue();
		assertThat(unset.updatedBy()).isNull();
		assertThat(unset.categoryCode()).isEqualTo(TrainingFixtures.CATEGORY);
		assertThat(unset.levels()).extracting(level -> level.level().code())
			.containsExactly("level-1", "level-2", "level-3");
		assertThat(unset.levels()).allSatisfy(level -> assertThat(level.requiredModules()).isEmpty());

		assertThatThrownBy(() -> replace("no-such-skill", 0, level("level-1", null, published.id())))
			.isInstanceOf(TrainingSkillNotFoundException.class);
		assertThatThrownBy(() -> replace(SKILL, 0, level("level-1", null, published.id()),
				level("level-1", null, published.id())))
			.isInstanceOf(InvalidTrainingRequestException.class);
		assertThatThrownBy(() -> replace(SKILL, 0, level("level-9", null, published.id()),
				level("level-2", null, draft.id(), retired.id(), UuidV7.next())))
			.isInstanceOfSatisfying(TrainingInvalidInputException.class,
					invalid -> assertThat(invalid.errors()).containsExactly(
							new TrainingInvalidInputException.InputError("/levels/0/levelCode",
									"unknown_certification_level"),
							new TrainingInvalidInputException.InputError("/levels/1/requiredModuleIds/0",
									"module_not_published"),
							new TrainingInvalidInputException.InputError("/levels/1/requiredModuleIds/1",
									"module_not_published"),
							new TrainingInvalidInputException.InputError("/levels/1/requiredModuleIds/2",
									"module_not_published")));
		assertThatThrownBy(() -> replace(SKILL, 1, level("level-1", null, published.id())))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);

		CertificationPathView first = replace(SKILL, 0, level("level-2", 24, published.id()));
		assertThat(first.pathVersion()).isEqualTo(1);
		assertThat(first.lockVersion()).isEqualTo(1);
		assertThat(first.illustrative()).isFalse();
		assertThat(first.updatedAt()).isEqualTo(NOW);
		// The approver (Q1); the proposer is on the change.
		assertThat(first.updatedBy()).isEqualTo(TrainingActorView.staff(TrainingFixtures.CHECKER_ID));
		assertThat(first.levels()).extracting(level -> level.level().code())
			.containsExactly("level-1", "level-2", "level-3");
		assertThat(first.levels().get(1).requiredModules()).singleElement().satisfies(ref -> {
			assertThat(ref.moduleId()).isEqualTo(published.id());
			assertThat(ref.code()).isEqualTo(published.code());
			assertThat(ref.status()).isEqualTo(TrainingModuleStatus.PUBLISHED);
			assertThat(ref.names()).isNotEmpty();
		});
		assertThat(first.levels().get(1).validForMonths()).isEqualTo(24);
		assertThat(first.levels().get(0).requiredModules()).isEmpty();

		assertThatThrownBy(() -> replace(SKILL, 0, level("level-1", null, published.id())))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
		// The AuditLog is append-only and shared by every test: count this replacement's entry only.
		long replacements = this.fixtures.count("audit_log", Map.of("action", CertificationPathService.REPLACED_ACTION));
		CertificationPathView second = replace(SKILL, 1);
		assertThat(second.pathVersion()).isEqualTo(2);
		assertThat(second.levels()).allSatisfy(level -> assertThat(level.requiredModules()).isEmpty());
		assertThat(this.fixtures.count("audit_log", Map.of("action", CertificationPathService.REPLACED_ACTION)))
			.isEqualTo(replacements + 1);
		assertThat(this.fixtures.jdbc.sql("""
				select details::text from audit_log where action = :action order by occurred_at desc, chain_seq desc
				limit 1
				""")
			.param("action", CertificationPathService.REPLACED_ACTION)
			.query(String.class)
			.single()).contains("\"pathVersion\":2", "\"skillCode\":\"" + SKILL + "\"");
	}

	@Test
	void aModuleOnAPathCannotBeRetiredAndShowsTheLevelsThatRequireIt() {
		TrainingModuleView module = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-2", null, module.id()));

		TrainingModuleView shown = inEthiopia(() -> this.fixtures.library.get(module.id()));
		assertThat(shown.requiredBy()).containsExactly(new CertificationLevelRef(SKILL, "level-2"));
		assertThatThrownBy(() -> this.fixtures.retire(module.id())).isInstanceOf(TrainingStateConflictException.class);
		assertThat(this.fixtures.statusOf("training_modules", module.id())).isEqualTo("PUBLISHED");

		this.fixtures.path(SKILL);
		assertThat(this.fixtures.retire(module.id()).status()).isEqualTo(TrainingModuleStatus.RETIRED);
	}

	@Test
	void theProviderAppShowsTheLadderAndListsTheModulesOnItsPathsFirst() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		TrainingModuleView off = this.fixtures.published(TrainingFixtures.uniqueCode("a-off-path"),
				TrainingFixtures.content(true, false));
		this.fixtures.path(SKILL, level("level-1", 12, first.id()), level("level-2", null, second.id()));
		Provider provider = this.fixtures.provider();

		// Applied for the cleaning category: the cleaner path shows before any award.
		List<MyCertificationView> before = inEthiopia(() -> this.myCertifications.list(provider.account()));
		assertThat(before).singleElement().satisfies(item -> {
			assertThat(item.skillCode()).isEqualTo(SKILL);
			assertThat(item.currentLevel()).isNull();
			assertThat(item.awards()).isEmpty();
			assertThat(item.nextLevel().level().code()).isEqualTo("level-1");
			assertThat(item.nextLevel().requiredModules()).singleElement()
				.satisfies(required -> assertThat(required.completed()).isFalse());
		});
		List<MyTrainingModuleSummaryView> modules = inEthiopia(() -> this.fixtures.my.modules(provider.account(), null));
		assertThat(modules).extracting(MyTrainingModuleSummaryView::moduleId).endsWith(off.id());
		assertThat(modules).filteredOn(item -> item.moduleId().equals(first.id()) || item.moduleId().equals(second.id()))
			.hasSize(2)
			.allSatisfy(item -> assertThat(item.relevantSkillCodes()).containsExactly(SKILL));
		assertThat(modules).filteredOn(item -> item.moduleId().equals(off.id()))
			.singleElement()
			.satisfies(item -> assertThat(item.relevantSkillCodes()).isEmpty());

		this.fixtures.pass(provider, first.id());

		MyCertificationView after = inEthiopia(() -> this.myCertifications.list(provider.account())).getFirst();
		assertThat(after.currentLevel().code()).isEqualTo("level-1");
		assertThat(after.currentLevel().names()).isNotEmpty();
		assertThat(after.awards()).singleElement().satisfies(award -> {
			assertThat(award.level().code()).isEqualTo("level-1");
			assertThat(award.expiresOn()).isEqualTo(LocalDate.of(2028, 1, 9));
		});
		assertThat(after.nextLevel().level().code()).isEqualTo("level-2");
		assertThat(after.nextLevel().requiredModules()).extracting(MyCertificationView.RequiredModule::moduleId,
				MyCertificationView.RequiredModule::completed)
			.containsExactly(org.assertj.core.groups.Tuple.tuple(first.id(), true),
					org.assertj.core.groups.Tuple.tuple(second.id(), false));
		assertThatThrownBy(() -> inEthiopia(() -> this.myCertifications.list(UuidV7.next())))
			.isInstanceOf(TrainingProviderNotFoundException.class);
	}

	@Test
	void theAwardListFiltersAndPagesNewestFirst() {
		TrainingModuleView first = this.fixtures.published(true, false);
		TrainingModuleView second = this.fixtures.published(true, false);
		this.fixtures.path(SKILL, level("level-1", null, first.id()), level("level-2", null, second.id()));
		Provider one = this.fixtures.provider();
		Provider two = this.fixtures.provider();
		this.fixtures.pass(one, first.id());
		this.clock.fixAt(NOW.plusSeconds(60));
		this.fixtures.pass(two, first.id());
		this.clock.fixAt(NOW.plusSeconds(120));
		this.fixtures.pass(two, second.id());
		CertificationAwardView revoked = inEthiopia(
				() -> this.fixtures.awards.revoke(award(two, "level-2").id(), "Test reason", STAFF));

		CertificationAwardPage all = inEthiopia(() -> this.fixtures.awards.list(null, null, null, null, null, 2));
		assertThat(all.items()).extracting(CertificationAwardView::awardedAt)
			.containsExactly(NOW.plusSeconds(120), NOW.plusSeconds(60));
		assertThat(all.nextCursor()).isNotNull();
		CertificationAwardPage rest = inEthiopia(
				() -> this.fixtures.awards.list(null, null, null, null, all.nextCursor(), 2));
		assertThat(rest.items()).extracting(CertificationAwardView::providerId).containsExactly(one.id());
		assertThat(rest.nextCursor()).isNull();

		assertThat(inEthiopia(() -> this.fixtures.awards.list(two.id(), null, null, null, null, 10)).items()).hasSize(2);
		assertThat(inEthiopia(() -> this.fixtures.awards.list(null, SKILL, "level-1", null, null, 10)).items())
			.hasSize(2);
		assertThat(inEthiopia(() -> this.fixtures.awards.list(null, "no-such-skill", null, null, null, 10)).items())
			.isEmpty();
		assertThat(inEthiopia(() -> this.fixtures.awards
			.list(null, null, null, List.of(CertificationAwardStatus.REVOKED), null, 10)).items())
			.extracting(CertificationAwardView::id)
			.containsExactly(revoked.id());
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.awards.list(null, null, null, null, "bm90LWEtY3Vyc29y", 10)))
			.isInstanceOf(TrainingInvalidCursorException.class);
		// Another market sees none of them.
		assertThat(MarketScope.call(TrainingFixtures.UGANDA,
				() -> this.fixtures.awards.list(null, null, null, null, null, 10)).items()).isEmpty();
	}

	@Test
	void thePublishedServicesNeedAMarket() {
		assertThatThrownBy(() -> this.fixtures.paths.list()).isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.paths.propose(SKILL, 0, List.of(), null, STAFF))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.awards.list(null, null, null, null, null, 10))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.fixtures.awards.revoke(UuidV7.next(), "Test reason", STAFF))
			.isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> this.myCertifications.list(UuidV7.next()))
			.isInstanceOf(MarketScopeRequiredException.class);
	}

	// --- Helpers ---

	private CertificationPathView replace(String skillCode, long lockVersion, CertificationPathLevelInput... levels) {
		return this.fixtures.replace(skillCode, lockVersion, levels);
	}

	private CertificationAwardView award(Provider provider, String levelCode) {
		return this.fixtures.awardsOf(provider.id())
			.stream()
			.filter(award -> award.levelCode().equals(levelCode))
			.findFirst()
			.orElseThrow();
	}

	/** Changes a path and waits until its listener has run. */
	private void pathChange(Runnable change) {
		long before = this.fixtures.jdbc.sql("select count(*) from shared_processed_event where consumer = :consumer")
			.param("consumer", CertificationPathListener.CONSUMER)
			.query(Long.class)
			.single();
		change.run();
		eventually(() -> this.fixtures.jdbc.sql("select count(*) from shared_processed_event where consumer = :consumer")
			.param("consumer", CertificationPathListener.CONSUMER)
			.query(Long.class)
			.single() > before);
	}

	/** Evaluates every path for the provider, holding their lock, as a new completion does. */
	private List<UUID> evaluate(UUID providerId) {
		return this.fixtures.inTransaction(() -> {
			this.locks.lock(providerId);
			return this.engine.evaluate(providerId).stream().map(award -> award.id()).toList();
		});
	}

	private long audited(String action, UUID targetId) {
		return this.fixtures.count("audit_log", Map.of("action", action, "target_id", targetId.toString()));
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Timed out");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
