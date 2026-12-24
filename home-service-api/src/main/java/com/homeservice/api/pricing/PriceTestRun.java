package com.homeservice.api.pricing;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionRef;

/**
 * The price test cases run against a price book version before it is published (Design §5.6):
 * its own test cases and, when it would supersede a published version, that version's test cases
 * too. A price that a published version's test case covers therefore cannot change without
 * maker-checker approval, even when the maker also changed the expected price in the draft.
 *
 * @param tested the version tested
 * @param supersedes the latest published version of the same price book, whose test cases were
 * also run, or {@code null} if there is none
 * @param results every result: the tested version's test cases first, then the superseded
 * version's
 */
public record PriceTestRun(PriceBookVersion tested, @Nullable ConfigVersionRef supersedes,
		List<PriceTestCaseResult> results) {

	public PriceTestRun {
		Objects.requireNonNull(tested, "tested");
		results = List.copyOf(results);
	}

	/** Whether every test case gave its expected price. */
	public boolean passed() {
		return results.stream().allMatch(PriceTestCaseResult::passed);
	}

	/** The test cases that did not. */
	public List<PriceTestCaseResult> failures() {
		return results.stream().filter(result -> !result.passed()).toList();
	}

}
