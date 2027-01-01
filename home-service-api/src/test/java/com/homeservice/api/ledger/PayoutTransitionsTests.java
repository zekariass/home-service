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
 * The payout batch, item and method tables on their own (no database). {@code PayoutsIntegrationTest}
 * runs them through the services: the maker-checker rule, the bank file and the bank's result.
 */
class PayoutTransitionsTests {

	static final TransitionTableTestFactory.Fixtures<PayoutBatchStatus, PayoutBatchEvent, PayoutBatchTransitions.Context> BATCH = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public PayoutBatchTransitions.Context passingContext(
				Transition<PayoutBatchStatus, PayoutBatchEvent, PayoutBatchTransitions.Context> row) {
			return new PayoutBatchTransitions.Context("Test note", true);
		}

		@Override
		public Optional<PayoutBatchTransitions.Context> failingContext(
				Transition<PayoutBatchStatus, PayoutBatchEvent, PayoutBatchTransitions.Context> row) {
			if (row.guard().equals(PayoutBatchTransitions.NOTE_GIVEN)) {
				return Optional.of(new PayoutBatchTransitions.Context(" ", true));
			}
			if (row.guard().equals(PayoutBatchTransitions.EVERY_ITEM_FINAL)) {
				return Optional.of(new PayoutBatchTransitions.Context("Test note", false));
			}
			return Optional.empty();
		}

		@Override
		public PayoutBatchTransitions.Context anyContext(PayoutBatchStatus state, PayoutBatchEvent event) {
			return new PayoutBatchTransitions.Context("Test note", true);
		}

	};

	static final TransitionTableTestFactory.Fixtures<PayoutItemStatus, PayoutItemEvent, PayoutItemTransitions.Context> ITEM = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public PayoutItemTransitions.Context passingContext(
				Transition<PayoutItemStatus, PayoutItemEvent, PayoutItemTransitions.Context> row) {
			return new PayoutItemTransitions.Context(PayoutFailureCode.REJECTED);
		}

		@Override
		public Optional<PayoutItemTransitions.Context> failingContext(
				Transition<PayoutItemStatus, PayoutItemEvent, PayoutItemTransitions.Context> row) {
			if (row.guard().equals(PayoutItemTransitions.FAILURE_CODE_GIVEN)) {
				return Optional.of(new PayoutItemTransitions.Context(null));
			}
			return Optional.empty();
		}

		@Override
		public PayoutItemTransitions.Context anyContext(PayoutItemStatus state, PayoutItemEvent event) {
			return new PayoutItemTransitions.Context(PayoutFailureCode.OTHER);
		}

	};

	static final TransitionTableTestFactory.Fixtures<PayoutMethodStatus, PayoutMethodEvent, PayoutMethodTransitions.Context> METHOD = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public PayoutMethodTransitions.Context passingContext(
				Transition<PayoutMethodStatus, PayoutMethodEvent, PayoutMethodTransitions.Context> row) {
			return new PayoutMethodTransitions.Context();
		}

		@Override
		public Optional<PayoutMethodTransitions.Context> failingContext(
				Transition<PayoutMethodStatus, PayoutMethodEvent, PayoutMethodTransitions.Context> row) {
			return Optional.empty();
		}

		@Override
		public PayoutMethodTransitions.Context anyContext(PayoutMethodStatus state, PayoutMethodEvent event) {
			return new PayoutMethodTransitions.Context();
		}

	};

	@TestFactory
	Stream<DynamicNode> theBatchTableAppliesExactlyItsRows() {
		return TransitionTableTestFactory.forTable(PayoutBatchTransitions.TABLE, BATCH).tests();
	}

	@TestFactory
	Stream<DynamicNode> theItemTableAppliesExactlyItsRows() {
		return TransitionTableTestFactory.forTable(PayoutItemTransitions.TABLE, ITEM).tests();
	}

	@TestFactory
	Stream<DynamicNode> theMethodTableAppliesExactlyItsRows() {
		return TransitionTableTestFactory.forTable(PayoutMethodTransitions.TABLE, METHOD).tests();
	}

	@Test
	void noBatchLeavesPendingApprovalExceptByAStaffDecision() {
		assertThat(PayoutBatchTransitions.TABLE.transitions())
			.filteredOn(row -> row.from() == PayoutBatchStatus.PENDING_APPROVAL)
			.allSatisfy(row -> {
				assertThat(row.event()).isIn(PayoutBatchEvent.APPROVE, PayoutBatchEvent.REJECT);
				assertThat(row.allowedActors()).containsExactly(ActorType.STAFF);
			})
			.hasSize(2);
		assertThat(PayoutBatchTransitions.TABLE.terminalStates()).containsExactlyInAnyOrder(
				PayoutBatchStatus.COMPLETED, PayoutBatchStatus.REJECTED, PayoutBatchStatus.CANCELLED);
	}

	@Test
	void anItemIsPaidOrFailedOnlyAfterItWasSent() {
		assertThat(PayoutItemTransitions.TABLE.transitions())
			.filteredOn(row -> row.to() == PayoutItemStatus.PAID || row.to() == PayoutItemStatus.FAILED)
			.allSatisfy(row -> assertThat(row.from()).isEqualTo(PayoutItemStatus.SENT))
			.hasSize(2);
		assertThat(PayoutItemTransitions.TABLE.terminalStates()).containsExactlyInAnyOrder(PayoutItemStatus.PAID,
				PayoutItemStatus.FAILED, PayoutItemStatus.CANCELLED);
	}

}
