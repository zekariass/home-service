package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Context;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Event;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory.Fixtures;

/**
 * Tests generated from the configuration-version lifecycle table (Design §8.5): every row, guard,
 * disallowed actor type and undefined (state, event) pair. {@code ConfigVersionsIntegrationTest}
 * runs the important rows through the service against a real database.
 */
class ConfigVersionLifecycleTests {

	/** All facts false: every guard of the table holds. */
	private static final Context PASSING = new Context(false, false, false);

	/**
	 * Also used by {@code ConfigVersionLifecycleIntegrationTest}, which runs the same cases through
	 * the service.
	 */
	static final Fixtures<Status, Event, Context> FIXTURES = new Fixtures<>() {

		@Override
		public Context passingContext(Transition<Status, Event, Context> row) {
			return PASSING;
		}

		@Override
		public Optional<Context> failingContext(Transition<Status, Event, Context> row) {
			return switch (row.guard().name()) {
				case "approval-not-required" -> Optional.of(new Context(true, false, false));
				case "approver-is-not-maker" -> Optional.of(new Context(false, true, false));
				case "not-currently-active" -> Optional.of(new Context(false, false, true));
				default -> Optional.empty();
			};
		}

		@Override
		public Context anyContext(Status state, Event event) {
			return PASSING;
		}

	};

	@TestFactory
	Stream<DynamicNode> configVersionTransitions() {
		return TransitionTableTestFactory.forTable(ConfigVersionLifecycle.TABLE, FIXTURES).tests();
	}

	@Test
	void onlyADraftLeadsToPublicationAndClosedStatusesAreTerminal() {
		assertThat(ConfigVersionLifecycle.TABLE.terminalStates()).containsExactlyInAnyOrder(Status.ARCHIVED,
				Status.REJECTED, Status.DISCARDED);
		assertThat(ConfigVersionLifecycle.TABLE.transitions())
			.filteredOn(row -> row.to() == Status.PUBLISHED)
			.extracting(Transition::from)
			.containsExactlyInAnyOrder(Status.DRAFT, Status.PENDING_APPROVAL);
		assertThat(ConfigVersionLifecycle.TABLE.transitions()).noneMatch(row -> row.to() == Status.DRAFT);
	}

	@Test
	void publishingAndApprovingAskForThePublishedSideEffect() {
		assertThat(ConfigVersionLifecycle.TABLE.find(Status.DRAFT, Event.PUBLISH).orElseThrow().sideEffects())
			.containsExactly(ConfigVersionLifecycle.VERSION_PUBLISHED);
		assertThat(ConfigVersionLifecycle.TABLE.find(Status.PENDING_APPROVAL, Event.APPROVE)
			.orElseThrow()
			.sideEffects()).containsExactly(ConfigVersionLifecycle.VERSION_PUBLISHED);
		assertThat(ConfigVersionLifecycle.TABLE.find(Status.PUBLISHED, Event.ARCHIVE).orElseThrow().sideEffects())
			.containsExactly(ConfigVersionLifecycle.VERSION_ARCHIVED);
	}

}
