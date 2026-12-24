package com.homeservice.api.pricing;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.money.Money;

/**
 * The result of one price test case run against a price book version.
 *
 * @param definedIn the version whose test case it is: the tested version itself, or the
 * published version it would supersede
 * @param name the test case's name
 * @param outcome whether it gave its expected price
 * @param expectedTotal the total it expects
 * @param actual the price the tested version gives, or {@code null} if the case was not priced
 * ({@link Outcome#NOT_PRICED}, {@link Outcome#REMOVED}, {@link Outcome#INPUT_CHANGED})
 * @param problem why the case was not priced, or {@code null} if it was
 */
public record PriceTestCaseResult(ConfigVersionRef definedIn, String name, Outcome outcome, Money expectedTotal,
		@Nullable PriceQuote actual, @Nullable String problem) {

	private static final Set<Outcome> NOT_PRICED = EnumSet.of(Outcome.NOT_PRICED, Outcome.REMOVED,
			Outcome.INPUT_CHANGED);

	public PriceTestCaseResult {
		Objects.requireNonNull(definedIn, "definedIn");
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(expectedTotal, "expectedTotal");
		if (NOT_PRICED.contains(outcome) != (actual == null)) {
			throw new IllegalArgumentException("Only a test case that was not priced has no price");
		}
		if ((actual == null) != (problem != null)) {
			throw new IllegalArgumentException("A test case that was not priced says why, and only then");
		}
	}

	/** Whether it gave its expected price. */
	public boolean passed() {
		return outcome == Outcome.PASSED;
	}

	/** Which test case, for messages: the version that defines it and its name. */
	public String label() {
		return definedIn + "#" + name;
	}

	/** Without amounts, which are kept out of logs. */
	@Override
	public String toString() {
		return "PriceTestCaseResult[" + label() + ", " + outcome + "]";
	}

	/** How a test case ended. */
	public enum Outcome {

		/** The price is the expected one. */
		PASSED,

		/** The price differs from the expected one. */
		CHANGED,

		/** The tested version cannot price the test case's input (for example an unknown variant). */
		NOT_PRICED,

		/**
		 * A test case of the superseded version that the tested version no longer has (no test
		 * case of that name).
		 */
		REMOVED,

		/**
		 * A test case of the superseded version whose name the tested version uses for another
		 * input.
		 */
		INPUT_CHANGED

	}

}
