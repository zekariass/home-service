package com.homeservice.api.shared.statemachine;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One row of a {@link TransitionTable}: in state {@code from}, the event {@code event}, applied by
 * one of the {@code allowedActors} while {@code guard} holds, moves the record to {@code to} and
 * asks the caller to run {@code sideEffects}.
 *
 * @param <S> the state enum
 * @param <E> the event enum
 * @param <C> the context type guards read
 * @param from the state the row starts from
 * @param event the event that triggers it
 * @param guard the condition it needs, {@link Guard#none()} if none
 * @param to the target state
 * @param sideEffects the hooks to run after the transition, in order
 * @param allowedActors the actor types that may apply it, never empty
 */
public record Transition<S extends Enum<S>, E extends Enum<E>, C>(S from, E event, Guard<C> guard, S to,
		List<SideEffect> sideEffects, Set<ActorType> allowedActors) {

	public Transition {
		Objects.requireNonNull(from, "from");
		Objects.requireNonNull(event, "event");
		Objects.requireNonNull(guard, "guard");
		Objects.requireNonNull(to, "to");
		sideEffects = List.copyOf(sideEffects);
		if (allowedActors.isEmpty()) {
			throw new IllegalArgumentException(
					"Transition " + from + " --" + event + "--> " + to + " must allow at least one actor type");
		}
		allowedActors = Collections.unmodifiableSet(EnumSet.copyOf(allowedActors));
	}

	public boolean allows(ActorType actorType) {
		return this.allowedActors.contains(actorType);
	}

	/**
	 * The actor types this row does not allow, in declaration order.
	 */
	public Set<ActorType> disallowedActors() {
		return Collections.unmodifiableSet(EnumSet.complementOf(EnumSet.copyOf(this.allowedActors)));
	}

	public boolean isGuarded() {
		return !this.guard.isNone();
	}

	@Override
	public String toString() {
		return this.from + " --" + this.event + "--> " + this.to + " [guard " + this.guard + ", actors "
				+ this.allowedActors + ", side effects " + this.sideEffects + "]";
	}

}
