package com.homeservice.api.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The provider module's three transition tables on their own (no database).
 * {@code ProviderTransitionTablesIntegrationTest} runs the same generated tests through the
 * module's services.
 */
class ProviderTransitionTablesTests {

	static final TransitionTableTestFactory.Fixtures<ProviderStatus, ProviderLifecycle.Event, ProviderLifecycle.Context> PROVIDER_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public ProviderLifecycle.Context passingContext(
				Transition<ProviderStatus, ProviderLifecycle.Event, ProviderLifecycle.Context> row) {
			return ProviderLifecycle.Context.NONE;
		}

		@Override
		public ProviderLifecycle.Context anyContext(ProviderStatus state, ProviderLifecycle.Event event) {
			return ProviderLifecycle.Context.NONE;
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
			return StageOutcomeLifecycle.Context.NONE;
		}

		@Override
		public StageOutcomeLifecycle.Context anyContext(StageOutcomeLifecycle.State state,
				StageOutcomeLifecycle.Event event) {
			return StageOutcomeLifecycle.Context.NONE;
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

	@Test
	void offboardedAndClosedRecordsAreFinal() {
		assertThat(ProviderLifecycle.TABLE.terminalStates()).containsExactlyInAnyOrder(ProviderStatus.OFFBOARDED,
				ProviderStatus.APPLICATION_CLOSED);
	}

	@Test
	void endingARecordEndsItsDocuments() {
		assertThat(ProviderLifecycle.TABLE.transitions()).filteredOn(row -> !row.to().isOpen())
			.isNotEmpty()
			.allSatisfy(row -> assertThat(row.sideEffects()).containsExactly(ProviderLifecycle.END_RECORD));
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

}
