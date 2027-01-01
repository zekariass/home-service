package com.homeservice.api.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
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
 * The earning transition table on its own (no database). {@code EarningsIntegrationTest} runs the
 * same generated tests through {@link EarningsService}.
 */
class EarningTransitionsTests {

	/** The hold ends at this instant in every fixture. */
	static final Instant HOLD_ENDS = Instant.parse("2026-12-20T10:00:00Z");

	static final String REASON = "Dispute upheld for the customer (test)";

	/**
	 * Contexts for the generated tests: the hold is over, nothing holds the earning and a reason is
	 * given, unless the row's guard is the one being failed. RELEASE and ADD_TO_PAYOUT fail because
	 * a hold stops the earning; {@link #aReleaseWaitsForTheWindowAndForEveryHold} covers the window.
	 */
	static final TransitionTableTestFactory.Fixtures<EarningStatus, EarningEvent, EarningContext> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public EarningContext passingContext(Transition<EarningStatus, EarningEvent, EarningContext> row) {
			return new EarningContext(HOLD_ENDS, HOLD_ENDS, REASON);
		}

		@Override
		public Optional<EarningContext> failingContext(Transition<EarningStatus, EarningEvent, EarningContext> row) {
			if (row.guard().equals(EarningTransitions.HOLD_PERIOD_ELAPSED_AND_NOT_HELD)
					|| row.guard().equals(EarningTransitions.NOT_HELD)) {
				return Optional.of(new EarningContext(HOLD_ENDS, HOLD_ENDS, REASON, true));
			}
			if (row.guard().equals(EarningTransitions.REASON_GIVEN)) {
				return Optional.of(new EarningContext(HOLD_ENDS, HOLD_ENDS, " "));
			}
			return Optional.empty();
		}

		@Override
		public EarningContext anyContext(EarningStatus state, EarningEvent event) {
			return new EarningContext(HOLD_ENDS, HOLD_ENDS, REASON);
		}

	};

	@TestFactory
	Stream<DynamicNode> theTableAppliesExactlyItsRows() {
		return TransitionTableTestFactory.forTable(EarningTransitions.TABLE, FIXTURES).tests();
	}

	@Test
	void paidAndReversedAreFinal() {
		assertThat(EarningTransitions.TABLE.terminalStates()).containsExactlyInAnyOrder(EarningStatus.PAID,
				EarningStatus.REVERSED);
	}

	@Test
	void customersAndProvidersNeverMoveAnEarning() {
		assertThat(EarningTransitions.TABLE.transitions()).allSatisfy(row -> assertThat(row.allowedActors())
			.doesNotContain(ActorType.CUSTOMER, ActorType.PROVIDER));
	}

	@Test
	void everyTransitionPostsToTheLedgerAndEveryReversalIsAudited() {
		assertThat(EarningTransitions.TABLE.transitions())
			.allSatisfy(row -> assertThat(row.sideEffects()).first().isEqualTo(EarningTransitions.POST_TO_LEDGER));
		assertThat(EarningTransitions.TABLE.transitions())
			.filteredOn(row -> row.to() == EarningStatus.REVERSED)
			.hasSize(2)
			.allSatisfy(row -> assertThat(row.sideEffects()).contains(EarningTransitions.AUDIT));
	}

	@Test
	void aReleaseWaitsForTheWindowAndForEveryHold() {
		Actor system = Actor.system("ledger-earning-release");
		assertThat(EarningTransitions.TABLE.apply(EarningStatus.PENDING, EarningEvent.RELEASE, system,
				new EarningContext(HOLD_ENDS, HOLD_ENDS, null, false)).to()).isEqualTo(EarningStatus.AVAILABLE);
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> EarningTransitions.TABLE.apply(EarningStatus.PENDING, EarningEvent.RELEASE, system,
					new EarningContext(HOLD_ENDS.minusMillis(1), HOLD_ENDS, null, false)))
			.satisfies(rejected -> assertThat(rejected.guard()).isEqualTo("hold-period-elapsed-and-not-held"));
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> EarningTransitions.TABLE.apply(EarningStatus.PENDING, EarningEvent.RELEASE, system,
					new EarningContext(HOLD_ENDS, HOLD_ENDS, null, true)))
			.satisfies(rejected -> assertThat(rejected.guard()).isEqualTo("hold-period-elapsed-and-not-held"));
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> EarningTransitions.TABLE.apply(EarningStatus.AVAILABLE, EarningEvent.ADD_TO_PAYOUT,
					system, new EarningContext(HOLD_ENDS, HOLD_ENDS, null, true)))
			.satisfies(rejected -> assertThat(rejected.guard()).isEqualTo("not-held"));
	}

	@Test
	void theHoldEndsAtItsInstant() {
		assertThat(new EarningContext(HOLD_ENDS, HOLD_ENDS, null).holdPeriodElapsed()).isTrue();
		assertThat(new EarningContext(HOLD_ENDS.minusNanos(1), HOLD_ENDS, null).holdPeriodElapsed()).isFalse();
		assertThat(new EarningContext(HOLD_ENDS, HOLD_ENDS, null).reasonGiven()).isFalse();
	}

}
