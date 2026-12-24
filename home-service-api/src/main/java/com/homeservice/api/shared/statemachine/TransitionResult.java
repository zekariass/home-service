package com.homeservice.api.shared.statemachine;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of a successful {@link TransitionTable#apply}: the record moves from {@code from}
 * to {@code to}. The caller stores the new status, records it in the status history and runs the
 * side effects, all in its own transaction.
 *
 * @param <S> the state enum
 * @param <E> the event enum
 * @param table the transition table's name
 * @param from the state before the transition
 * @param event the event applied
 * @param to the state after the transition
 * @param actor who applied the event
 * @param sideEffects the hooks the caller must run, in table order
 */
public record TransitionResult<S extends Enum<S>, E extends Enum<E>>(String table, S from, E event, S to,
		Actor actor, List<SideEffect> sideEffects) {

	public TransitionResult {
		Objects.requireNonNull(table, "table");
		Objects.requireNonNull(from, "from");
		Objects.requireNonNull(event, "event");
		Objects.requireNonNull(to, "to");
		Objects.requireNonNull(actor, "actor");
		sideEffects = List.copyOf(sideEffects);
	}

}
