package com.homeservice.api.shared.statemachine;

import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * A named condition a transition needs, evaluated over the caller's context (for example "the
 * offer has not expired"). The name appears in the transition table's documentation and in the
 * {@link TransitionRejectedException} raised when the guard fails.
 * <p>
 * Guards must be side-effect free: the engine may evaluate them for checks that end in a
 * rejection.
 *
 * @param <C> the context type the guard reads
 */
public final class Guard<C> {

	private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	private static final String NONE_NAME = "none";

	private static final Guard<?> NONE = new Guard<>(NONE_NAME, context -> true);

	private final String name;

	private final Predicate<? super C> predicate;

	private Guard(String name, Predicate<? super C> predicate) {
		this.name = name;
		this.predicate = predicate;
	}

	/**
	 * A guard with a name in lower-case kebab case, for example {@code offer-not-expired}.
	 */
	public static <C> Guard<C> of(String name, Predicate<? super C> predicate) {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(predicate, "predicate");
		if (!NAME.matcher(name).matches() || NONE_NAME.equals(name)) {
			throw new IllegalArgumentException(
					"Guard name must be lower-case kebab case and not 'none', for example 'offer-not-expired': " + name);
		}
		return new Guard<>(name, predicate);
	}

	/**
	 * The guard of a transition that has no condition: it always passes.
	 */
	@SuppressWarnings("unchecked")
	public static <C> Guard<C> none() {
		return (Guard<C>) NONE;
	}

	public String name() {
		return this.name;
	}

	public boolean isNone() {
		return this == NONE;
	}

	public boolean test(C context) {
		return this.predicate.test(context);
	}

	@Override
	public String toString() {
		return this.name;
	}

}
