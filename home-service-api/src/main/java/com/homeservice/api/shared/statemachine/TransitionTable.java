package com.homeservice.api.shared.statemachine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A state machine written down as a transition table (Design §8.5): one {@link Transition} row
 * per (from state, event) pair. A module declares one table per status domain, usually as a
 * constant, and applies every status change through {@link #apply}.
 *
 * <pre>{@code
 * static final TransitionTable<OfferStatus, OfferEvent, OfferContext> OFFER = TransitionTable
 *     .builder("offer", OfferStatus.class, OfferEvent.class, OfferContext.class)
 *     .transition(OfferStatus.DRAFT, OfferEvent.SEND, OfferStatus.SENT)
 *         .allowedActors(ActorType.STAFF)
 *         .guard(Guard.of("has-price-snapshot", OfferContext::hasPriceSnapshot))
 *         .sideEffects(SideEffect.named("schedule-offer-expiry"))
 *         .add()
 *     .build();
 * }</pre>
 *
 * <b>Rules the builder enforces.</b> Each (from state, event) pair has at most one row, so
 * applying an event is deterministic; a status change that depends on a condition is modelled as
 * two events chosen by the caller, not as two guarded rows. Every row allows at least one actor
 * type. A table is immutable once built and safe to share between threads.
 * <p>
 * <b>Introspection.</b> {@link #transitions()}, {@link #find}, {@link #transitionsFrom},
 * {@link #undefinedPairs()}, {@link #terminalStates()} and {@link #toMarkdown()} let documentation
 * and tests be generated from the table itself.
 *
 * @param <S> the state enum
 * @param <E> the event enum
 * @param <C> the context type guards read
 */
public final class TransitionTable<S extends Enum<S>, E extends Enum<E>, C> {

	private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9]*([-.][a-z0-9]+)*");

	private final String name;

	private final Class<S> stateType;

	private final Class<E> eventType;

	private final Class<C> contextType;

	private final List<Transition<S, E, C>> transitions;

	private final Map<S, Map<E, Transition<S, E, C>>> index;

	private TransitionTable(String name, Class<S> stateType, Class<E> eventType, Class<C> contextType,
			List<Transition<S, E, C>> transitions) {
		this.name = name;
		this.stateType = stateType;
		this.eventType = eventType;
		this.contextType = contextType;
		this.transitions = List.copyOf(transitions);
		Map<S, Map<E, Transition<S, E, C>>> byState = new EnumMap<>(stateType);
		for (Transition<S, E, C> transition : this.transitions) {
			Map<E, Transition<S, E, C>> byEvent = byState.computeIfAbsent(transition.from(),
					state -> new EnumMap<>(eventType));
			if (byEvent.putIfAbsent(transition.event(), transition) != null) {
				throw new IllegalArgumentException("Transition table '%s' has two rows for state %s and event %s"
					.formatted(name, transition.from(), transition.event()));
			}
		}
		this.index = byState;
	}

	/**
	 * Starts a table. The name identifies the state machine in errors and documentation, in lower
	 * case with hyphens or dots, for example {@code offer} or {@code booking.request}.
	 */
	public static <S extends Enum<S>, E extends Enum<E>, C> Builder<S, E, C> builder(String name, Class<S> stateType,
			Class<E> eventType, Class<C> contextType) {
		return new Builder<>(name, stateType, eventType, contextType);
	}

	/**
	 * Applies {@code event} to a record in state {@code current}. The checks run in this order, and
	 * the first that fails is reported: the table has a row for (current, event); the actor's type
	 * is allowed on that row; the row's guard holds for {@code context}. Guards are only evaluated
	 * for allowed actors.
	 * @return the target state and the side effects the caller must run
	 * @throws TransitionRejectedException if any check fails
	 */
	public TransitionResult<S, E> apply(S current, E event, Actor actor, C context) {
		Objects.requireNonNull(current, "current");
		Objects.requireNonNull(event, "event");
		Objects.requireNonNull(actor, "actor");
		Objects.requireNonNull(context, "context");
		Transition<S, E, C> transition = find(current, event).orElseThrow(
				() -> TransitionRejectedException.noSuchTransition(this.name, current, event, actor.type()));
		if (!transition.allows(actor.type())) {
			throw TransitionRejectedException.actorNotAllowed(this.name, current, event, actor.type(),
					transition.allowedActors());
		}
		if (!transition.guard().test(context)) {
			throw TransitionRejectedException.guardFailed(this.name, current, event, actor.type(),
					transition.guard().name());
		}
		return new TransitionResult<>(this.name, current, event, transition.to(), actor, transition.sideEffects());
	}

	public String name() {
		return this.name;
	}

	public Class<S> stateType() {
		return this.stateType;
	}

	public Class<E> eventType() {
		return this.eventType;
	}

	public Class<C> contextType() {
		return this.contextType;
	}

	/** Every row, in the order it was declared. */
	public List<Transition<S, E, C>> transitions() {
		return this.transitions;
	}

	/** Every state of the state enum, in declaration order. */
	public List<S> states() {
		return List.of(this.stateType.getEnumConstants());
	}

	/** Every event of the event enum, in declaration order. */
	public List<E> events() {
		return List.of(this.eventType.getEnumConstants());
	}

	/** The row for (from, event), if the table has one. */
	public Optional<Transition<S, E, C>> find(S from, E event) {
		Map<E, Transition<S, E, C>> byEvent = this.index.get(from);
		return Optional.ofNullable((byEvent != null) ? byEvent.get(event) : null);
	}

	/** The rows that start from {@code state}, in declaration order. */
	public List<Transition<S, E, C>> transitionsFrom(S state) {
		return this.transitions.stream().filter(transition -> transition.from() == state).toList();
	}

	/** States with no outgoing row: once there, a record stays there. */
	public Set<S> terminalStates() {
		Set<S> terminal = EnumSet.allOf(this.stateType);
		terminal.removeAll(this.index.keySet());
		return terminal;
	}

	/**
	 * Every (state, event) pair the table has no row for, in state then event order. Applying any
	 * of them is rejected with {@link TransitionRejectedException.Reason#NO_SUCH_TRANSITION}.
	 */
	public List<Map.Entry<S, E>> undefinedPairs() {
		List<Map.Entry<S, E>> pairs = new ArrayList<>();
		for (S state : states()) {
			for (E event : events()) {
				if (find(state, event).isEmpty()) {
					pairs.add(Map.entry(state, event));
				}
			}
		}
		return List.copyOf(pairs);
	}

	/**
	 * The table as a Markdown table, for the engineering handoff and Admin documentation.
	 */
	public String toMarkdown() {
		StringBuilder markdown = new StringBuilder();
		markdown.append("| From | Event | Guard | To | Side effects | Allowed actors |\n");
		markdown.append("|---|---|---|---|---|---|\n");
		for (Transition<S, E, C> transition : this.transitions) {
			markdown.append("| ")
				.append(transition.from().name())
				.append(" | ")
				.append(transition.event().name())
				.append(" | ")
				.append(transition.isGuarded() ? transition.guard().name() : "")
				.append(" | ")
				.append(transition.to().name())
				.append(" | ")
				.append(transition.sideEffects().stream().map(SideEffect::name).collect(Collectors.joining(", ")))
				.append(" | ")
				.append(transition.allowedActors().stream().map(Enum::name).collect(Collectors.joining(", ")))
				.append(" |\n");
		}
		return markdown.toString();
	}

	@Override
	public String toString() {
		return "TransitionTable[" + this.name + ", " + this.transitions.size() + " transitions]";
	}

	/**
	 * Builds a {@link TransitionTable}, one row at a time.
	 *
	 * @param <S> the state enum
	 * @param <E> the event enum
	 * @param <C> the context type guards read
	 */
	public static final class Builder<S extends Enum<S>, E extends Enum<E>, C> {

		private final String name;

		private final Class<S> stateType;

		private final Class<E> eventType;

		private final Class<C> contextType;

		private final List<Transition<S, E, C>> transitions = new ArrayList<>();

		private Builder(String name, Class<S> stateType, Class<E> eventType, Class<C> contextType) {
			Objects.requireNonNull(name, "name");
			if (!NAME.matcher(name).matches()) {
				throw new IllegalArgumentException(
						"Transition table name must be lower case with hyphens or dots, for example 'booking.request': "
								+ name);
			}
			this.name = name;
			this.stateType = Objects.requireNonNull(stateType, "stateType");
			this.eventType = Objects.requireNonNull(eventType, "eventType");
			this.contextType = Objects.requireNonNull(contextType, "contextType");
		}

		/**
		 * Starts a row. Finish it with {@link RowBuilder#add()}.
		 */
		public RowBuilder transition(S from, E event, S to) {
			return new RowBuilder(from, event, to);
		}

		/**
		 * Builds the table.
		 * @throws IllegalArgumentException if the table has no rows or two rows for the same
		 * (from state, event) pair
		 */
		public TransitionTable<S, E, C> build() {
			if (this.transitions.isEmpty()) {
				throw new IllegalArgumentException("Transition table '" + this.name + "' has no transitions");
			}
			return new TransitionTable<>(this.name, this.stateType, this.eventType, this.contextType,
					this.transitions);
		}

		/**
		 * One row being built. A row needs at least one allowed actor type; the guard defaults to
		 * {@link Guard#none()} and the side effects to none.
		 */
		public final class RowBuilder {

			private final S from;

			private final E event;

			private final S to;

			private Guard<C> guard = Guard.none();

			private List<SideEffect> sideEffects = List.of();

			private Set<ActorType> allowedActors = Set.of();

			private RowBuilder(S from, E event, S to) {
				this.from = Objects.requireNonNull(from, "from");
				this.event = Objects.requireNonNull(event, "event");
				this.to = Objects.requireNonNull(to, "to");
			}

			public RowBuilder guard(Guard<C> guard) {
				this.guard = Objects.requireNonNull(guard, "guard");
				return this;
			}

			public RowBuilder sideEffects(SideEffect... sideEffects) {
				this.sideEffects = List.of(sideEffects);
				return this;
			}

			public RowBuilder allowedActors(ActorType... actorTypes) {
				this.allowedActors = Set.copyOf(Arrays.asList(actorTypes));
				return this;
			}

			/**
			 * Adds the row to the table.
			 * @throws IllegalArgumentException if no actor type is allowed
			 */
			public Builder<S, E, C> add() {
				Builder.this.transitions.add(new Transition<>(this.from, this.event, this.guard, this.to,
						this.sideEffects, this.allowedActors));
				return Builder.this;
			}

		}

	}

}
