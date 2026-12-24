package com.homeservice.api.shared.statemachine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.statemachine.SampleDoor.Context;
import com.homeservice.api.shared.statemachine.SampleDoor.Event;
import com.homeservice.api.shared.statemachine.SampleDoor.State;

/**
 * Tests the test generator itself: it generates a test for every row and every undefined pair,
 * the generated tests pass against a correct implementation, and they fail against each kind of
 * wrong one.
 */
class TransitionTableTestFactoryTests {

	private static final TransitionTable<State, Event, Context> TABLE = SampleDoor.TABLE;

	@Test
	void generatesOneTestPerRowPerGuardPerRestrictedRowAndPerUndefinedPair() {
		Map<String, List<DynamicTest>> groups = generate(TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES));

		assertThat(groups.get(TransitionTableTestFactory.ROWS)).hasSize(TABLE.transitions().size()).hasSize(4);
		assertThat(groups.get(TransitionTableTestFactory.ROWS)).extracting(DynamicTest::getDisplayName)
			.containsExactly("CLOSED --OPEN_DOOR--> OPEN", "OPEN --CLOSE_DOOR--> CLOSED", "CLOSED --LOCK--> LOCKED",
					"LOCKED --UNLOCK--> CLOSED");
		assertThat(groups.get(TransitionTableTestFactory.GUARDS)).hasSize(2);
		assertThat(groups.get(TransitionTableTestFactory.DISALLOWED_ACTORS)).hasSize(4);
		// 3 states x 4 events = 12 pairs, 4 of which have a row.
		assertThat(groups.get(TransitionTableTestFactory.UNDEFINED_PAIRS)).hasSize(8);
	}

	@Test
	void generatedTestsPassAgainstTheTable() {
		Map<String, List<DynamicTest>> groups = generate(TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES));

		groups.values().forEach(tests -> assertThat(failures(tests)).isEmpty());
	}

	@Test
	void aWrongTargetStateFailsThatRowsTest() {
		var factory = TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES).executor((from, event, actor,
				context) -> {
			TransitionResult<State, Event> result = TABLE.apply(from, event, actor, context);
			return (event == Event.LOCK) ? new TransitionResult<>(result.table(), from, event, State.OPEN, actor,
					result.sideEffects()) : result;
		});

		assertThat(failures(generate(factory).get(TransitionTableTestFactory.ROWS)))
			.containsExactly("CLOSED --LOCK--> LOCKED");
	}

	@Test
	void missingSideEffectsFailThatRowsTest() {
		var factory = TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES).executor((from, event, actor,
				context) -> {
			TransitionResult<State, Event> result = TABLE.apply(from, event, actor, context);
			return new TransitionResult<>(result.table(), from, event, result.to(), actor, List.of());
		});

		assertThat(failures(generate(factory).get(TransitionTableTestFactory.ROWS)))
			.containsExactly("CLOSED --LOCK--> LOCKED", "LOCKED --UNLOCK--> CLOSED");
	}

	@Test
	void anImplementationIgnoringActorRulesFailsTheDisallowedActorTests() {
		var factory = TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES).executor((from, event, actor,
				context) -> {
			TransitionResult<State, Event> result = TABLE.apply(from, event, Actor.staff("anyone"), context);
			return new TransitionResult<>(result.table(), from, event, result.to(), actor, result.sideEffects());
		});
		Map<String, List<DynamicTest>> groups = generate(factory);

		assertThat(failures(groups.get(TransitionTableTestFactory.DISALLOWED_ACTORS))).hasSize(4);
		assertThat(failures(groups.get(TransitionTableTestFactory.ROWS))).isEmpty();
	}

	@Test
	void anImplementationCheckingTheGuardBeforeTheActorFailsTheDisallowedActorTests() {
		var factory = TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES).executor((from, event, actor,
				context) -> {
			TABLE.find(from, event).filter(row -> !row.guard().test(context)).ifPresent(row -> {
				throw TransitionRejectedException.guardFailed(TABLE.name(), from, event, actor.type(), row.guard().name());
			});
			return TABLE.apply(from, event, actor, context);
		});
		Map<String, List<DynamicTest>> groups = generate(factory);

		// The two guarded rows (LOCK and UNLOCK); the unguarded rows behave the same either way.
		assertThat(failures(groups.get(TransitionTableTestFactory.DISALLOWED_ACTORS)))
			.containsExactly("CLOSED --LOCK--> LOCKED is refused for [PROVIDER, SYSTEM, GATEWAY]",
					"LOCKED --UNLOCK--> CLOSED is refused for [PROVIDER, SYSTEM, GATEWAY]");
		assertThat(failures(groups.get(TransitionTableTestFactory.ROWS))).isEmpty();
	}

	@Test
	void anImplementationIgnoringGuardsFailsTheGuardTests() {
		var factory = TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES)
			.executor((from, event, actor, context) -> TABLE.apply(from, event, actor, Context.WITH_KEY));

		assertThat(failures(generate(factory).get(TransitionTableTestFactory.GUARDS))).hasSize(2);
	}

	@Test
	void anImplementationAcceptingUndefinedPairsFailsThoseTests() {
		var factory = TransitionTableTestFactory.forTable(TABLE, SampleDoor.FIXTURES).executor((from, event, actor,
				context) -> TABLE.find(from, event).isPresent() ? TABLE.apply(from, event, actor, context)
						: new TransitionResult<>(TABLE.name(), from, event, from, actor, List.of()));

		assertThat(failures(generate(factory).get(TransitionTableTestFactory.UNDEFINED_PAIRS))).hasSize(8)
			.contains("OPEN --LOCK--> rejected", "LOCKED --OPEN_DOOR--> rejected");
	}

	@Test
	void aGuardedRowWithoutAFailingContextFixtureFailsItsGuardTest() {
		TransitionTableTestFactory.Fixtures<State, Event, Context> withoutFailingContexts = new TransitionTableTestFactory.Fixtures<>() {

			@Override
			public Context passingContext(Transition<State, Event, Context> row) {
				return Context.WITH_KEY;
			}

			@Override
			public Optional<Context> failingContext(Transition<State, Event, Context> row) {
				return Optional.empty();
			}

			@Override
			public Context anyContext(State state, Event event) {
				return Context.WITH_KEY;
			}

		};
		List<DynamicTest> guardTests = generate(TransitionTableTestFactory.forTable(TABLE, withoutFailingContexts))
			.get(TransitionTableTestFactory.GUARDS);

		assertThat(failures(guardTests)).hasSize(2);
		assertThat(failureMessage(guardTests.getFirst())).contains("No failing context fixture for guard 'has-key'");
	}

	private static Map<String, List<DynamicTest>> generate(TransitionTableTestFactory<State, Event, Context> factory) {
		Map<String, List<DynamicTest>> groups = new LinkedHashMap<>();
		factory.tests().map(DynamicContainer.class::cast).forEach(container -> {
			String name = container.getDisplayName().substring((TABLE.name() + ": ").length());
			groups.put(name, container.getChildren().map(DynamicTest.class::cast).toList());
		});
		return groups;
	}

	private static List<String> failures(List<DynamicTest> tests) {
		List<String> failed = new ArrayList<>();
		for (DynamicTest test : tests) {
			if (failureMessage(test) != null) {
				failed.add(test.getDisplayName());
			}
		}
		return failed;
	}

	private static String failureMessage(DynamicTest test) {
		try {
			test.getExecutable().execute();
			return null;
		}
		catch (Throwable failure) {
			return String.valueOf(failure.getMessage());
		}
	}

}
