package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.CHECKER;
import static com.homeservice.api.training.TrainingFixtures.CHECKER_ID;
import static com.homeservice.api.training.TrainingFixtures.ETHIOPIA;
import static com.homeservice.api.training.TrainingFixtures.SKILL;
import static com.homeservice.api.training.TrainingFixtures.STAFF;
import static com.homeservice.api.training.TrainingFixtures.STAFF_ID;
import static com.homeservice.api.training.TrainingFixtures.inEthiopia;
import static com.homeservice.api.training.TrainingFixtures.level;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

/**
 * Certification path changes (training.yaml "CERTIFICATION PATH CHANGES", Q1, decided by the owner
 * on 2026-12-31): a change is proposed, changes nothing until a second staff member approves it,
 * and its proposer never approves it. All names and paths are fake and ILLUSTRATIVE.
 */
@IntegrationTest
class CertificationPathChangeIntegrationTest {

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
	void aChangeIsAppliedOnlyWhenASecondStaffMemberApprovesIt() {
		TrainingModuleView module = this.fixtures.published(true, false);
		long proposals = audited(CertificationPathService.PROPOSED_ACTION);
		long replacements = audited(CertificationPathService.REPLACED_ACTION);

		CertificationPathChangeView proposed = inEthiopia(() -> this.fixtures.paths.propose(SKILL, 0,
				List.of(level("level-1", null, module.id())), "Test note", STAFF));

		assertThat(proposed.status()).isEqualTo(CertificationPathChangeStatus.PENDING_APPROVAL);
		assertThat(proposed.proposedBy()).isEqualTo(TrainingActorView.staff(STAFF_ID));
		assertThat(proposed.proposedAt()).isEqualTo(NOW);
		assertThat(proposed.basedOnPathVersion()).isZero();
		assertThat(proposed.decidedBy()).isNull();
		assertThat(proposed.levels().get(0).requiredModules()).singleElement()
			.satisfies(ref -> assertThat(ref.moduleId()).isEqualTo(module.id()));
		// Nothing changes before the approval.
		assertThat(this.fixtures.pathOf(SKILL).pathVersion()).isZero();
		assertThat(inEthiopia(() -> this.fixtures.paths.pendingChanges())).extracting(CertificationPathChangeView::id)
			.containsExactly(proposed.id());
		assertThat(audited(CertificationPathService.PROPOSED_ACTION)).isEqualTo(proposals + 1);
		// One change of a skill's path at a time.
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.propose(SKILL, 0, List.of(), null, CHECKER)))
			.isInstanceOf(TrainingStateConflictException.class);

		// The maker never approves their own change.
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.approve(proposed.id(), STAFF)))
			.isInstanceOf(AccessNotPermittedException.class);
		assertThat(this.fixtures.statusOf("training_certification_path_changes", proposed.id()))
			.isEqualTo("PENDING_APPROVAL");
		assertThat(this.fixtures.pathOf(SKILL).pathVersion()).isZero();
		assertThat(audited(CertificationPathService.REPLACED_ACTION)).isEqualTo(replacements);

		CertificationPathView applied = inEthiopia(() -> this.fixtures.paths.approve(proposed.id(), CHECKER));

		assertThat(applied.pathVersion()).isEqualTo(1);
		assertThat(applied.updatedBy()).isEqualTo(TrainingActorView.staff(CHECKER_ID));
		assertThat(applied.levels().get(0).requiredModules()).singleElement()
			.satisfies(ref -> assertThat(ref.moduleId()).isEqualTo(module.id()));
		assertThat(this.fixtures.statusOf("training_certification_path_changes", proposed.id())).isEqualTo("APPROVED");
		assertThat(this.fixtures.jdbc.sql("""
				select decided_by_staff_id::text || ' ' || applied_path_version
				from training_certification_path_changes where id = :id
				""").param("id", proposed.id()).query(String.class).single()).isEqualTo(CHECKER_ID + " 1");
		assertThat(inEthiopia(() -> this.fixtures.paths.pendingChanges())).isEmpty();
		assertThat(inEthiopia(() -> this.fixtures.history.timeline(ETHIOPIA, CertificationPathChangeLifecycle.RECORD_TYPE,
				proposed.id())))
			.extracting(StatusHistoryEntry::newStatus, StatusHistoryEntry::event)
			.containsExactly(org.assertj.core.groups.Tuple.tuple("PENDING_APPROVAL", "PROPOSE"),
					org.assertj.core.groups.Tuple.tuple("APPROVED", "APPROVE"));
		// The approval is audited by its approver, naming the proposer; never the free-text note.
		assertThat(audited(CertificationPathService.REPLACED_ACTION)).isEqualTo(replacements + 1);
		assertThat(this.fixtures.jdbc.sql("""
				select actor_id || ' ' || details::text from audit_log
				where action = :action and details ->> 'changeId' = :change
				""")
			.param("action", CertificationPathService.REPLACED_ACTION)
			.param("change", proposed.id().toString())
			.query(String.class)
			.single()).startsWith(CHECKER_ID.toString())
			.contains("\"proposedByStaffId\":\"" + STAFF_ID + "\"", "\"pathVersion\":1")
			.doesNotContain("Test note");

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.approve(proposed.id(), CHECKER)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.approve(UuidV7.next(), CHECKER)))
			.isInstanceOf(CertificationPathChangeNotFoundException.class);
	}

	@Test
	void aRejectedChangeChangesNothing() {
		TrainingModuleView module = this.fixtures.published(true, false);
		CertificationPathChangeView proposed = inEthiopia(() -> this.fixtures.paths.propose(SKILL, 0,
				List.of(level("level-1", null, module.id())), null, STAFF));

		CertificationPathChangeView rejected = inEthiopia(
				() -> this.fixtures.paths.reject(proposed.id(), "Test reason", CHECKER));

		assertThat(rejected.status()).isEqualTo(CertificationPathChangeStatus.REJECTED);
		assertThat(rejected.decidedBy()).isEqualTo(TrainingActorView.staff(CHECKER_ID));
		assertThat(rejected.rejectionReason()).isEqualTo("Test reason");
		assertThat(rejected.appliedPathVersion()).isNull();
		assertThat(this.fixtures.pathOf(SKILL).pathVersion()).isZero();
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.approve(proposed.id(), CHECKER)))
			.isInstanceOf(TrainingStateConflictException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.reject(proposed.id(), "Test reason", CHECKER)))
			.isInstanceOf(TrainingStateConflictException.class);

		// The proposer withdraws their own change the same way, and may then propose again.
		CertificationPathChangeView again = inEthiopia(() -> this.fixtures.paths.propose(SKILL, 0,
				List.of(level("level-1", null, module.id())), null, STAFF));
		assertThat(inEthiopia(() -> this.fixtures.paths.reject(again.id(), "Test reason", STAFF)).status())
			.isEqualTo(CertificationPathChangeStatus.REJECTED);
		assertThat(this.fixtures.pathOf(SKILL).pathVersion()).isZero();
	}

	@Test
	void aChangeBasedOnAnOlderPathIsNotApplied() {
		TrainingModuleView module = this.fixtures.published(true, false);
		CertificationPathChangeView first = inEthiopia(() -> this.fixtures.paths.propose(SKILL, 0,
				List.of(level("level-1", null, module.id())), null, STAFF));
		inEthiopia(() -> this.fixtures.paths.approve(first.id(), CHECKER));
		// A change proposed before a path change is approved cannot be pending at the same time (one
		// pending change per skill), so the path can only move on through another approved change.
		CertificationPathChangeView second = inEthiopia(() -> this.fixtures.paths.propose(SKILL, 1, List.of(), null,
				STAFF));
		this.fixtures.jdbc.sql("update training_certification_paths set path_version = 2 where skill_code = :skill")
			.param("skill", SKILL)
			.update();

		assertThatThrownBy(() -> inEthiopia(() -> this.fixtures.paths.approve(second.id(), CHECKER)))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
		assertThat(this.fixtures.statusOf("training_certification_path_changes", second.id()))
			.isEqualTo("PENDING_APPROVAL");
	}

	private long audited(String action) {
		return this.fixtures.count("audit_log", Map.of("action", action));
	}

}
