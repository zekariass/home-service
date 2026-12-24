package com.homeservice.api.communications.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.delivery.DeliveryStatusTable.DeliveryContext;
import com.homeservice.api.communications.delivery.DeliveryStatusTable.DeliveryEvent;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The delivery state machine as a table: every row, every disallowed actor and every missing pair,
 * generated from the table (the engine only; {@code DeliveryStatusIntegrationTest} runs the same
 * cases through the module against the database).
 */
class DeliveryStatusTableTests {

	static final TransitionTableTestFactory.Fixtures<DeliveryStatus, DeliveryEvent, DeliveryContext> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public DeliveryContext passingContext(Transition<DeliveryStatus, DeliveryEvent, DeliveryContext> row) {
			return DeliveryContext.NONE;
		}

		@Override
		public DeliveryContext anyContext(DeliveryStatus state, DeliveryEvent event) {
			return DeliveryContext.NONE;
		}

	};

	@TestFactory
	Stream<DynamicNode> theTableBehavesAsDeclared() {
		return TransitionTableTestFactory.forTable(DeliveryStatusTable.TABLE, FIXTURES).tests();
	}

	@Test
	void deliveredAndFailedAreFinal() {
		assertThat(DeliveryStatusTable.TABLE.terminalStates()).containsExactlyInAnyOrder(DeliveryStatus.DELIVERED,
				DeliveryStatus.FAILED);
	}

	@Test
	void theTableHasTheStatesOfTheDeliveryLog() {
		assertThat(DeliveryStatusTable.TABLE.name()).isEqualTo("communications.delivery");
		assertThat(DeliveryStatusTable.TABLE.states()).containsExactly(DeliveryStatus.PENDING, DeliveryStatus.SENT,
				DeliveryStatus.DELIVERED, DeliveryStatus.FAILED, DeliveryStatus.RETRYING);
		assertThat(DeliveryStatusTable.TABLE.transitions()).hasSize(12);
	}

}
