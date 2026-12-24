package com.homeservice.api.pricing;

import java.util.Objects;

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
 * @param actual the price the tested version gives, or {@code null} if it cannot price the input
 * @param problem why the input cannot be priced, for {@link Outcome#NOT_PRICED}
 */
public record PriceTestCaseResult(ConfigVersionRef definedIn, String name, Outcome outcome, Money expectedTotal,
		@Nullable PriceQuote actual, @Nullable String problem) {

	public PriceTestCaseResult {
		Objects.requireNonNull(definedIn, "definedIn");
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(expectedTotal, "expectedTotal");
		if ((outcome == Outcome.NOT_PRICED) != (actual == null)) {
			throw new IllegalArgumentException("Only a test case that could not be priced has no price");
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

	/** How a test case ended. */
	public enum Outcome {

		/** The price is the expected one. */
		PASSED,

		/** The price differs from the expected one. */
		CHANGED,

		/** The tested version cannot price the test case's input (for example an unknown variant). */
		NOT_PRICED

	}

}
