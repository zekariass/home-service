package com.homeservice.api.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The reversal request table on its own (no database): a checker approves, or rejects with a note.
 * {@code LedgerContractIntegrationTest} runs the decisions through the API, the maker-checker rule
 * included.
 */
class EarningReversalTransitionsTests {

	static final TransitionTableTestFactory.Fixtures<EarningReversalStatus, EarningReversalEvent, EarningReversalTransitions.Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public EarningReversalTransitions.Context passingContext(
				Transition<EarningReversalStatus, EarningReversalEvent, EarningReversalTransitions.Context> row) {
			return new EarningReversalTransitions.Context("Test note");
		}

		@Override
		public Optional<EarningReversalTransitions.Context> failingContext(
				Transition<EarningReversalStatus, EarningReversalEvent, EarningReversalTransitions.Context> row) {
			if (row.guard().equals(EarningReversalTransitions.NOTE_GIVEN)) {
				return Optional.of(new EarningReversalTransitions.Context(" "));
			}
			return Optional.empty();
		}

		@Override
		public EarningReversalTransitions.Context anyContext(EarningReversalStatus state, EarningReversalEvent event) {
			return new EarningReversalTransitions.Context("Test note");
		}

	};

	@TestFactory
	Stream<DynamicNode> theTableAppliesExactlyItsRows() {
		return TransitionTableTestFactory.forTable(EarningReversalTransitions.TABLE, FIXTURES).tests();
	}

	@Test
	void onlyStaffDecideAndADecisionIsFinal() {
		assertThat(EarningReversalTransitions.TABLE.transitions())
			.allSatisfy(row -> assertThat(row.allowedActors()).containsExactly(ActorType.STAFF));
		assertThat(EarningReversalTransitions.TABLE.terminalStates())
			.containsExactlyInAnyOrder(EarningReversalStatus.APPROVED, EarningReversalStatus.REJECTED);
	}

}
