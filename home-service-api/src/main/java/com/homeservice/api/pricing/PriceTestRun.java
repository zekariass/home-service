package com.homeservice.api.pricing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.money.Money;

/**
 * The price test cases run against a price book version before it is approved (Design §5.6): its
 * own test cases and, when it would supersede a published version, every test case of that
 * version too. A superseded test case the tested version no longer has, or has under the same
 * name with another input, fails as {@link PriceTestCaseResult.Outcome#REMOVED} or
 * {@link PriceTestCaseResult.Outcome#INPUT_CHANGED}. A price that a published version's test case
 * covers therefore cannot change without the checker seeing it, even when the maker also changed
 * the expected price, or replaced the test cases in an earlier version.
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

	/** Whether every test case of the tested version itself gave its expected price. */
	public boolean ownTestCasesPassed() {
		return results.stream()
			.filter(result -> result.definedIn().equals(tested.ref()))
			.allMatch(PriceTestCaseResult::passed);
	}

	/**
	 * Identifies this run's outcome: the tested and superseded versions, and every result with the
	 * prices it gave. The checker passes the fingerprint of the run they reviewed to
	 * {@link PricingAdministration#approve}, which refuses if the run would now come out
	 * differently.
	 */
	public String fingerprint() {
		StringBuilder text = new StringBuilder();
		text.append(tested.ref()).append('|').append(tested.contentHash()).append('|').append(supersedes).append('\n');
		for (PriceTestCaseResult result : results) {
			text.append(result.label()).append('|').append(result.outcome()).append('|')
				.append(plain(result.expectedTotal()));
			PriceQuote actual = result.actual();
			if (actual != null) {
				text.append('|').append(plain(actual.total()));
				actual.lines().forEach(line -> text.append('|').append(line.rule()).append('=').append(plain(line.amount())));
			}
			text.append('\n');
		}
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	/**
	 * A line for the approval's reason in the status history and audit log: how many test cases
	 * passed and which did not, by name and outcome, without prices.
	 */
	public String summary() {
		String summary = "Price test run " + fingerprint() + ": " + (results.size() - failures().size()) + " of "
				+ results.size() + " passed";
		if (passed()) {
			return summary;
		}
		return summary + "; not passed: " + failures().stream()
			.map(failure -> failure.label() + " " + failure.outcome())
			.collect(Collectors.joining(", "));
	}

	private static String plain(Money money) {
		return money.amount().stripTrailingZeros().toPlainString() + " " + money.currency();
	}

}
