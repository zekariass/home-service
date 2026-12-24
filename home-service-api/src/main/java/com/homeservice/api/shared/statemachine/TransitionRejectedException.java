package com.homeservice.api.shared.statemachine;

import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * Thrown by {@link TransitionTable#apply} when an event cannot be applied. {@link #reason()} says
 * which check failed, and the message states it in words, for example
 * {@code door: event LOCK is not allowed in state OPEN (no such row in the transition table)}.
 * <p>
 * The message names states, events, actor types and guards, never the actor's identifier, so it
 * is safe to log.
 */
public class TransitionRejectedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * Why a transition was rejected. The engine checks them in this order and reports the first
	 * that fails.
	 */
	public enum Reason {

		/** The table has no row for this (state, event) pair. */
		NO_SUCH_TRANSITION,

		/** The row exists, but the actor's type is not one of its allowed actor types. */
		ACTOR_NOT_ALLOWED,

		/** The row exists and the actor is allowed, but the row's guard does not hold. */
		GUARD_FAILED

	}

	private final String table;

	private final Reason reason;

	private final Enum<?> state;

	private final Enum<?> event;

	private final ActorType actorType;

	private final @Nullable String guard;

	private TransitionRejectedException(String table, Reason reason, Enum<?> state, Enum<?> event,
			ActorType actorType, @Nullable String guard, String message) {
		super(message);
		this.table = table;
		this.reason = reason;
		this.state = state;
		this.event = event;
		this.actorType = actorType;
		this.guard = guard;
	}

	static TransitionRejectedException noSuchTransition(String table, Enum<?> state, Enum<?> event,
			ActorType actorType) {
		return new TransitionRejectedException(table, Reason.NO_SUCH_TRANSITION, state, event, actorType, null,
				"%s: event %s is not allowed in state %s (no such row in the transition table)".formatted(table,
						event.name(), state.name()));
	}

	static TransitionRejectedException actorNotAllowed(String table, Enum<?> state, Enum<?> event,
			ActorType actorType, Set<ActorType> allowed) {
		return new TransitionRejectedException(table, Reason.ACTOR_NOT_ALLOWED, state, event, actorType, null,
				"%s: actor type %s may not apply event %s in state %s (allowed actor types: %s)".formatted(table,
						actorType.name(), event.name(), state.name(), allowed));
	}

	static TransitionRejectedException guardFailed(String table, Enum<?> state, Enum<?> event,
			ActorType actorType, String guard) {
		return new TransitionRejectedException(table, Reason.GUARD_FAILED, state, event, actorType,
				Objects.requireNonNull(guard),
				"%s: event %s in state %s was refused because guard '%s' does not hold".formatted(table, event.name(),
						state.name(), guard));
	}

	/** The transition table's name. */
	public String table() {
		return this.table;
	}

	public Reason reason() {
		return this.reason;
	}

	/** The record's state when the event was applied. */
	public Enum<?> state() {
		return this.state;
	}

	public Enum<?> event() {
		return this.event;
	}

	public ActorType actorType() {
		return this.actorType;
	}

	/** The failing guard's name, for {@link Reason#GUARD_FAILED}; otherwise {@code null}. */
	public @Nullable String guard() {
		return this.guard;
	}

}
