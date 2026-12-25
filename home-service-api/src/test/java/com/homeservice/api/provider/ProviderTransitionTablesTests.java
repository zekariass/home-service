package com.homeservice.api.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The provider module's four transition tables on their own (no database).
 * {@code ProviderTransitionTablesIntegrationTest} runs the same generated tests through the
 * module's services.
 */
class ProviderTransitionTablesTests {

	static final TransitionTableTestFactory.Fixtures<ProviderStatus, ProviderLifecycle.Event, ProviderLifecycle.Context> PROVIDER_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public ProviderLifecycle.Context passingContext(
				Transition<ProviderStatus, ProviderLifecycle.Event, ProviderLifecycle.Context> row) {
			return ProviderLifecycle.Context.READY;
		}

		@Override
		public Optional<ProviderLifecycle.Context> failingContext(
				Transition<ProviderStatus, ProviderLifecycle.Event, ProviderLifecycle.Context> row) {
			return switch (row.guard().name()) {
				case "activation-requirements-met" -> Optional.of(new ProviderLifecycle.Context(false));
				default -> Optional.empty();
			};
		}

		@Override
		public ProviderLifecycle.Context anyContext(ProviderStatus state, ProviderLifecycle.Event event) {
			return ProviderLifecycle.Context.READY;
		}

		@Override
		public Actor actor(ActorType type) {
			return staffAsFixtureStaff(type);
		}

	};

	static final TransitionTableTestFactory.Fixtures<StageOutcomeLifecycle.State, StageOutcomeLifecycle.Event, StageOutcomeLifecycle.Context> STAGE_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public StageOutcomeLifecycle.Context passingContext(
				Transition<StageOutcomeLifecycle.State, StageOutcomeLifecycle.Event, StageOutcomeLifecycle.Context> row) {
			return StageOutcomeLifecycle.Context.READY;
		}

		/** Each guard fails on one of its conditions; the other conditions hold. */
		@Override
		public Optional<StageOutcomeLifecycle.Context> failingContext(
				Transition<StageOutcomeLifecycle.State, StageOutcomeLifecycle.Event, StageOutcomeLifecycle.Context> row) {
			return switch (row.guard().name()) {
				case "recordable" -> Optional.of(new StageOutcomeLifecycle.Context(true, false, true));
				case "recordable-on-verified-document" -> Optional.of(new StageOutcomeLifecycle.Context(true, true, false));
				default -> Optional.empty();
			};
		}

		@Override
		public StageOutcomeLifecycle.Context anyContext(StageOutcomeLifecycle.State state,
				StageOutcomeLifecycle.Event event) {
			return StageOutcomeLifecycle.Context.READY;
		}

		@Override
		public Actor actor(ActorType type) {
			return staffAsFixtureStaff(type);
		}

	};

	/** Every guard holds, except the one a guard test fails. */
	static final TransitionTableTestFactory.Fixtures<ProviderDocumentStatus, DocumentLifecycle.Event, DocumentLifecycle.Context> DOCUMENT_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public DocumentLifecycle.Context passingContext(
				Transition<ProviderDocumentStatus, DocumentLifecycle.Event, DocumentLifecycle.Context> row) {
			return DocumentLifecycle.Context.READY;
		}

		@Override
		public Optional<DocumentLifecycle.Context> failingContext(
				Transition<ProviderDocumentStatus, DocumentLifecycle.Event, DocumentLifecycle.Context> row) {
			return switch (row.guard().name()) {
				case "files-ready" -> Optional.of(new DocumentLifecycle.Context(true, true, true));
				case "expiry-not-passed" -> Optional.of(new DocumentLifecycle.Context(true, false, false));
				default -> Optional.empty();
			};
		}

		@Override
		public DocumentLifecycle.Context anyContext(ProviderDocumentStatus state, DocumentLifecycle.Event event) {
			return DocumentLifecycle.Context.READY;
		}

		@Override
		public Actor actor(ActorType type) {
			return staffAsFixtureStaff(type);
		}

	};

	/** Staff actors carry a staff ID, as the services require. */
	static final TransitionTableTestFactory.Fixtures<LeaveRequestStatus, LeaveLifecycle.Event, LeaveLifecycle.Context> LEAVE_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public LeaveLifecycle.Context passingContext(
				Transition<LeaveRequestStatus, LeaveLifecycle.Event, LeaveLifecycle.Context> row) {
			return LeaveLifecycle.Context.READY;
		}

		@Override
		public Optional<LeaveLifecycle.Context> failingContext(
				Transition<LeaveRequestStatus, LeaveLifecycle.Event, LeaveLifecycle.Context> row) {
			return switch (row.guard().name()) {
				case "leave-start-not-passed" -> Optional.of(new LeaveLifecycle.Context(false, false, true));
				case "leave-not-started" -> Optional.of(new LeaveLifecycle.Context(true, false, true));
				case "leave-not-ended" -> Optional.of(new LeaveLifecycle.Context(false, false, false));
				default -> Optional.empty();
			};
		}

		@Override
		public LeaveLifecycle.Context anyContext(LeaveRequestStatus state, LeaveLifecycle.Event event) {
			return LeaveLifecycle.Context.READY;
		}

		@Override
		public Actor actor(ActorType type) {
			return staffAsFixtureStaff(type);
		}

	};

	static Actor staffAsFixtureStaff(ActorType type) {
		return (type == ActorType.STAFF) ? ProviderFixtures.STAFF : new Actor(type, "test-" + type.name().toLowerCase(java.util.Locale.ROOT));
	}

	@TestFactory
	Stream<DynamicNode> theProviderTable() {
		return TransitionTableTestFactory.forTable(ProviderLifecycle.TABLE, PROVIDER_FIXTURES).tests();
	}

	@TestFactory
	Stream<DynamicNode> theStageOutcomeTable() {
		return TransitionTableTestFactory.forTable(StageOutcomeLifecycle.TABLE, STAGE_FIXTURES).tests();
	}

	@TestFactory
	Stream<DynamicNode> theDocumentTable() {
		return TransitionTableTestFactory.forTable(DocumentLifecycle.TABLE, DOCUMENT_FIXTURES).tests();
	}

	@TestFactory
	Stream<DynamicNode> theLeaveTable() {
		return TransitionTableTestFactory.forTable(LeaveLifecycle.TABLE, LEAVE_FIXTURES).tests();
	}

	@Test
	void offboardedAndClosedRecordsAreFinal() {
		assertThat(ProviderLifecycle.TABLE.terminalStates()).containsExactlyInAnyOrder(ProviderStatus.OFFBOARDED,
				ProviderStatus.APPLICATION_CLOSED);
	}

	@Test
	void endingARecordEndsItsDocumentsAndCancelsItsOpenLeave() {
		assertThat(ProviderLifecycle.TABLE.transitions()).filteredOn(row -> !row.to().isOpen())
			.isNotEmpty()
			.allSatisfy(row -> assertThat(row.sideEffects()).containsExactly(ProviderLifecycle.END_RECORD,
					ProviderLifecycle.CANCEL_OPEN_LEAVE, ProviderLifecycle.PUBLISH_STATUS_CHANGED));
	}

	@Test
	void everyStatusChangeIsPublished() {
		assertThat(ProviderLifecycle.TABLE.transitions())
			.allSatisfy(row -> assertThat(row.sideEffects()).endsWith(ProviderLifecycle.PUBLISH_STATUS_CHANGED));
	}

	@Test
	void activationIsGuardedByItsRequirementsAndPassesTheActivationStage() {
		assertThat(ProviderLifecycle.TABLE.find(ProviderStatus.APPLICANT, ProviderLifecycle.Event.ACTIVATE))
			.hasValueSatisfying(row -> {
				assertThat(row.guard().name()).isEqualTo("activation-requirements-met");
				assertThat(row.sideEffects()).containsExactly(ProviderLifecycle.PASS_ACTIVATION_STAGE,
						ProviderLifecycle.PUBLISH_STATUS_CHANGED);
			});
	}

	@Test
	void everyStageOutcomeIsGuardedAndChangesEligibility() {
		assertThat(StageOutcomeLifecycle.TABLE.transitions()).isNotEmpty().allSatisfy(row -> {
			assertThat(row.isGuarded()).isTrue();
			assertThat(row.guard().name()).isEqualTo((row.event() == StageOutcomeLifecycle.Event.PASS)
					? "recordable-on-verified-document" : "recordable");
			assertThat(row.sideEffects()).containsExactly(StageOutcomeLifecycle.PUBLISH_ELIGIBILITY_CHANGED);
		});
	}

	@Test
	void aStageOutcomeIsRefusedForAClosedRecordAStageTheAccessDoesNotCoverOrAnUnverifiedDocument() {
		StageOutcomeLifecycle.Context closed = new StageOutcomeLifecycle.Context(false, true, true);
		StageOutcomeLifecycle.Context notCovered = new StageOutcomeLifecycle.Context(true, false, true);
		StageOutcomeLifecycle.Context unverified = new StageOutcomeLifecycle.Context(true, true, false);
		for (StageOutcomeLifecycle.Context context : List.of(closed, notCovered, unverified)) {
			assertThat(catchThrowableOfType(TransitionRejectedException.class,
					() -> StageOutcomeLifecycle.TABLE.apply(StageOutcomeLifecycle.State.NOT_RECORDED,
							StageOutcomeLifecycle.Event.PASS, ProviderFixtures.STAFF, context))
				.reason()).isEqualTo(TransitionRejectedException.Reason.GUARD_FAILED);
		}
		for (StageOutcomeLifecycle.Context context : List.of(closed, notCovered)) {
			assertThat(catchThrowableOfType(TransitionRejectedException.class,
					() -> StageOutcomeLifecycle.TABLE.apply(StageOutcomeLifecycle.State.NOT_RECORDED,
							StageOutcomeLifecycle.Event.FAIL, ProviderFixtures.STAFF, context))
				.reason()).isEqualTo(TransitionRejectedException.Reason.GUARD_FAILED);
		}
		// A FAILED outcome rests on no document.
		assertThat(StageOutcomeLifecycle.TABLE.apply(StageOutcomeLifecycle.State.NOT_RECORDED,
				StageOutcomeLifecycle.Event.FAIL, ProviderFixtures.STAFF, unverified).to())
			.isEqualTo(StageOutcomeLifecycle.State.FAILED);
	}

	@Test
	void onlyTheSystemExpiresOrSupersedesADocument() {
		assertThat(DocumentLifecycle.TABLE.transitions())
			.filteredOn(row -> row.event() == DocumentLifecycle.Event.EXPIRE
					|| row.event() == DocumentLifecycle.Event.SUPERSEDE)
			.hasSize(2)
			.allSatisfy(row -> assertThat(row.allowedActors()).containsExactly(ActorType.SYSTEM));
	}

	@Test
	void aDocumentLeavingVerifiedWithoutAReplacementChangesEligibility() {
		assertThat(DocumentLifecycle.TABLE.transitions())
			.filteredOn(row -> row.from() == ProviderDocumentStatus.VERIFIED
					&& row.event() != DocumentLifecycle.Event.SUPERSEDE)
			.allSatisfy(row -> assertThat(row.sideEffects()).contains(DocumentLifecycle.PUBLISH_ELIGIBILITY_CHANGED));
	}

	@Test
	void verifyingSchedulesTheExpiryTimers() {
		assertThat(DocumentLifecycle.TABLE.transitions())
			.filteredOn(row -> row.to() == ProviderDocumentStatus.VERIFIED)
			.singleElement()
			.satisfies(row -> assertThat(row.sideEffects()).containsExactly(DocumentLifecycle.SCHEDULE_EXPIRY_TIMERS));
	}

	@Test
	void onlyStaffDecideLeaveAndApprovedLeaveIsCancelledBeforeItStartsUnlessStaffCancelIt() {
		assertThat(LeaveLifecycle.TABLE.transitions())
			.filteredOn(row -> row.event() == LeaveLifecycle.Event.APPROVE || row.event() == LeaveLifecycle.Event.DECLINE
					|| row.event() == LeaveLifecycle.Event.CANCEL_STARTED)
			.hasSize(3)
			.allSatisfy(row -> assertThat(row.allowedActors()).containsExactly(ActorType.STAFF));
		assertThat(LeaveLifecycle.TABLE.find(LeaveRequestStatus.REQUESTED, LeaveLifecycle.Event.APPROVE))
			.hasValueSatisfying(row -> assertThat(row.guard().name()).isEqualTo("leave-start-not-passed"));
		assertThat(LeaveLifecycle.TABLE.find(LeaveRequestStatus.APPROVED, LeaveLifecycle.Event.CANCEL))
			.hasValueSatisfying(row -> assertThat(row.guard().name()).isEqualTo("leave-not-started"));
		assertThat(LeaveLifecycle.TABLE.find(LeaveRequestStatus.APPROVED, LeaveLifecycle.Event.CANCEL_STARTED))
			.hasValueSatisfying(row -> assertThat(row.guard().name()).isEqualTo("leave-not-ended"));
		assertThat(LeaveLifecycle.TABLE.terminalStates()).containsExactlyInAnyOrder(LeaveRequestStatus.DECLINED,
				LeaveRequestStatus.CANCELLED);
	}

	@Test
	void approvedLeaveAppearingOrDisappearingChangesAvailability() {
		assertThat(LeaveLifecycle.TABLE.transitions())
			.filteredOn(row -> row.from() == LeaveRequestStatus.APPROVED || row.to() == LeaveRequestStatus.APPROVED)
			.hasSize(3)
			.allSatisfy(row -> assertThat(row.sideEffects()).contains(LeaveLifecycle.PUBLISH_AVAILABILITY_CHANGED));
	}

}
