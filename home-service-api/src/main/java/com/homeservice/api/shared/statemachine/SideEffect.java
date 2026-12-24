package com.homeservice.api.shared.statemachine;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A named hook to run after a successful transition, for example {@code schedule-offer-expiry}
 * or {@code notify-customer}. The engine only returns the names, in table order; the calling
 * module runs them inside its own transaction (or publishes an event that does).
 *
 * @param name the hook's name in lower-case kebab case
 */
public record SideEffect(String name) {

	private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	public SideEffect {
		Objects.requireNonNull(name, "name");
		if (!NAME.matcher(name).matches()) {
			throw new IllegalArgumentException(
					"Side effect name must be lower-case kebab case, for example 'notify-customer': " + name);
		}
	}

	public static SideEffect named(String name) {
		return new SideEffect(name);
	}

	@Override
	public String toString() {
		return this.name;
	}

}
