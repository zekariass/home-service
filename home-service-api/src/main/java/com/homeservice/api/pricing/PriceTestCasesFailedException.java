package com.homeservice.api.pricing;

import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Sending a price book version for approval was refused because one of its own price test cases
 * does not give its expected price (Design §5.6). The version stays a draft: its test cases must
 * describe its own prices, so the checker sees real price changes only as failures of the
 * superseded version's test cases ({@link PriceTestRun}).
 */
@ResponseStatus(code = HttpStatus.CONFLICT,
		reason = "A price test case of the version does not give its expected price; correct it before approval.")
public class PriceTestCasesFailedException extends RuntimeException {

	private final transient PriceTestRun run;

	public PriceTestCasesFailedException(PriceTestRun run) {
		super("Price book " + run.tested().ref() + " fails " + run.failures().size() + " of " + run.results().size()
				+ " price test cases: " + run.failures().stream().map(PriceTestCaseResult::label).toList()
				+ "; its own test cases must give its prices before it is sent for approval");
		this.run = Objects.requireNonNull(run, "run");
	}

	/** The test run, for the maker. */
	public PriceTestRun run() {
		return run;
	}

}
