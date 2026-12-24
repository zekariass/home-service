package com.homeservice.api.shared.statemachine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.fail;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.DynamicTest;

import com.homeservice.api.shared.statemachine.TransitionRejectedException.Reason;

/**
 * Generates JUnit tests from a {@link TransitionTable} (Design §8.5, §15.11). Return
 * {@link #tests()} from a {@code @TestFactory} method:
 *
 * <pre>{@code
 * @TestFactory
 * Stream<DynamicNode> offerTransitions() {
 *     return TransitionTableTestFactory.forTable(OfferTransitions.TABLE, new OfferFixtures()).tests();
 * }
 * }</pre>
 *
 * It generates four groups of tests:
 * <ol>
 * <li><b>One test per row:</b> every allowed actor type, with a context in which the guard holds,
 * reaches the row's target state and gets the row's side effects.</li>
 * <li><b>One test per guarded row:</b> with a context in which the guard fails, the event is
 * rejected with {@link Reason#GUARD_FAILED}. A guarded row without a failing context fixture fails
 * this test, so every guard is exercised both ways.</li>
 * <li><b>One test per row that some actor types may not use:</b> each of them is rejected with
 * {@link Reason#ACTOR_NOT_ALLOWED}, with the failing guard context where the row has one, so the
 * actor check is proven to come before the guard.</li>
 * <li><b>One test per (state, event) pair the table has no row for:</b> every actor type is
 * rejected with {@link Reason#NO_SUCH_TRANSITION}.</li>
 * </ol>
 * By default the tests run against {@link TransitionTable#apply}, which only checks the table's
 * guards and actor rules against the fixtures. A module should pass its own {@link Executor} with
 * {@link #executor}, running the same tests through its application service (record in the
 * {@code from} state, event applied, status and history read back), so the tests prove that the
 * service implements exactly the table.
 *
 * @param <S> the state enum
 * @param <E> the event enum
 * @param <C> the context type guards read
 */
public final class TransitionTableTestFactory<S extends Enum<S>, E extends Enum<E>, C> {

	/** Display name of the group with one test per row. */
	public static final String ROWS = "every row succeeds for its allowed actors";

	/** Display name of the group with one test per guarded row. */
	public static final String GUARDS = "every guard rejects when it does not hold";

	/** Display name of the group with one test per row with disallowed actor types. */
	public static final String DISALLOWED_ACTORS = "every row rejects disallowed actor types";

	/** Display name of the group with one test per (state, event) pair without a row. */
	public static final String UNDEFINED_PAIRS = "every (state, event) pair without a row is rejected";

	/**
	 * Supplies the contexts and actors the generated tests use.
	 *
	 * @param <S> the state enum
	 * @param <E> the event enum
	 * @param <C> the context type guards read
	 */
	public interface Fixtures<S extends Enum<S>, E extends Enum<E>, C> {

		/** A context in which the row's guard holds. */
		C passingContext(Transition<S, E, C> row);

		/**
		 * A context in which the row's guard fails. Called only for guarded rows; returning empty
		 * makes that row's guard test fail.
		 */
		default Optional<C> failingContext(Transition<S, E, C> row) {
			return Optional.empty();
		}

		/** Any context, used for (state, event) pairs that have no row. */
		C anyContext(S state, E event);

		/** The actor used for an actor type. */
		default Actor actor(ActorType type) {
			return new Actor(type, "test-" + type.name().toLowerCase());
		}

	}

	/**
	 * Applies an event the way the code under test does. It returns the result of a successful
	 * transition and throws {@link TransitionRejectedException} for a rejected one.
	 *
	 * @param <S> the state enum
	 * @param <E> the event enum
	 * @param <C> the context type guards read
	 */
	@FunctionalInterface
	public interface Executor<S extends Enum<S>, E extends Enum<E>, C> {

		TransitionResult<S, E> apply(S from, E event, Actor actor, C context);

	}

	private final TransitionTable<S, E, C> table;

	private final Fixtures<S, E, C> fixtures;

	private Executor<S, E, C> executor;

	private TransitionTableTestFactory(TransitionTable<S, E, C> table, Fixtures<S, E, C> fixtures) {
		this.table = Objects.requireNonNull(table, "table");
		this.fixtures = Objects.requireNonNull(fixtures, "fixtures");
		this.executor = table::apply;
	}

	public static <S extends Enum<S>, E extends Enum<E>, C> TransitionTableTestFactory<S, E, C> forTable(
			TransitionTable<S, E, C> table, Fixtures<S, E, C> fixtures) {
		return new TransitionTableTestFactory<>(table, fixtures);
	}

	/**
	 * Runs the generated tests through {@code executor} instead of {@link TransitionTable#apply}.
	 */
	public TransitionTableTestFactory<S, E, C> executor(Executor<S, E, C> executor) {
		this.executor = Objects.requireNonNull(executor, "executor");
		return this;
	}

	/** The generated tests, grouped in one container per group. */
	public Stream<DynamicNode> tests() {
		return Stream.of(container(ROWS, rowTests()), container(GUARDS, guardTests()),
				container(DISALLOWED_ACTORS, disallowedActorTests()), container(UNDEFINED_PAIRS, undefinedPairTests()));
	}

	private DynamicContainer container(String name, List<DynamicTest> tests) {
		return DynamicContainer.dynamicContainer(this.table.name() + ": " + name, tests.stream());
	}

	private List<DynamicTest> rowTests() {
		return this.table.transitions().stream().map(row -> DynamicTest.dynamicTest(label(row), () -> {
			for (ActorType type : row.allowedActors()) {
				Actor actor = this.fixtures.actor(type);
				TransitionResult<S, E> result = this.executor.apply(row.from(), row.event(), actor,
						this.fixtures.passingContext(row));
				assertThat(result.to()).as("%s applied by %s", label(row), type).isEqualTo(row.to());
				assertThat(result.from()).as("from state").isEqualTo(row.from());
				assertThat(result.event()).as("event").isEqualTo(row.event());
				assertThat(result.actor()).as("actor").isEqualTo(actor);
				assertThat(result.sideEffects()).as("side effects of %s", label(row)).isEqualTo(row.sideEffects());
			}
		})).toList();
	}

	private List<DynamicTest> guardTests() {
		return this.table.transitions()
			.stream()
			.filter(Transition::isGuarded)
			.map(row -> DynamicTest.dynamicTest(label(row) + " is refused when guard '" + row.guard().name()
					+ "' does not hold", () -> {
						C failing = this.fixtures.failingContext(row)
							.orElseGet(() -> fail("No failing context fixture for guard '%s' of %s. Return one from "
									+ "Fixtures.failingContext so the guard is tested both ways.", row.guard().name(),
									label(row)));
						for (ActorType type : row.allowedActors()) {
							assertRejected(row.from(), row.event(), type, failing, Reason.GUARD_FAILED);
						}
					}))
			.toList();
	}

	private List<DynamicTest> disallowedActorTests() {
		return this.table.transitions()
			.stream()
			.filter(row -> !row.disallowedActors().isEmpty())
			.map(row -> DynamicTest.dynamicTest(label(row) + " is refused for " + row.disallowedActors(), () -> {
				// With a failing guard where there is one: an implementation that checks the guard
				// before the actor would then report GUARD_FAILED and fail this test.
				C context = row.isGuarded() ? this.fixtures.failingContext(row).orElseGet(() -> this.fixtures.passingContext(row))
						: this.fixtures.passingContext(row);
				for (ActorType type : row.disallowedActors()) {
					assertRejected(row.from(), row.event(), type, context, Reason.ACTOR_NOT_ALLOWED);
				}
			}))
			.toList();
	}

	private List<DynamicTest> undefinedPairTests() {
		return this.table.undefinedPairs()
			.stream()
			.map(pair -> DynamicTest.dynamicTest(pair.getKey().name() + " --" + pair.getValue().name() + "--> rejected",
					() -> {
						for (ActorType type : ActorType.values()) {
							assertRejected(pair.getKey(), pair.getValue(), type,
									this.fixtures.anyContext(pair.getKey(), pair.getValue()), Reason.NO_SUCH_TRANSITION);
						}
					}))
			.toList();
	}

	private void assertRejected(S from, E event, ActorType type, C context, Reason expected) {
		TransitionRejectedException rejection = catchThrowableOfType(TransitionRejectedException.class,
				() -> this.executor.apply(from, event, this.fixtures.actor(type), context));
		assertThat(rejection).as("%s --%s--> by %s must be rejected with %s", from, event, type, expected)
			.isNotNull();
		assertThat(rejection.reason()).as("rejection reason for %s --%s--> by %s", from, event, type)
			.isEqualTo(expected);
		assertThat(rejection.state()).as("rejected state").isEqualTo(from);
		assertThat(rejection.event()).as("rejected event").isEqualTo(event);
		assertThat(rejection.actorType()).as("rejected actor type").isEqualTo(type);
	}

	private String label(Transition<S, E, C> row) {
		return row.from().name() + " --" + row.event().name() + "--> " + row.to().name();
	}

}
