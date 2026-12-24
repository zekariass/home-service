package com.homeservice.api.pricing;

import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Publishing a price book version was refused because a price test case does not give its
 * expected price (Design §5.6). The version stays a draft; to publish it anyway, the maker sends
 * it for maker-checker approval ({@link PricingAdministration#submitForApproval}).
 */
@ResponseStatus(code = HttpStatus.CONFLICT,
		reason = "A price test case does not give its expected price; the version needs approval.")
public class PriceTestCasesFailedException extends RuntimeException {

	private final transient PriceTestRun run;

	public PriceTestCasesFailedException(PriceTestRun run) {
		super("Price book " + run.tested().ref() + " fails " + run.failures().size() + " of " + run.results().size()
				+ " price test cases: " + run.failures().stream().map(PriceTestCaseResult::label).toList()
				+ "; send it for approval to publish it anyway");
		this.run = Objects.requireNonNull(run, "run");
	}

	/** The test run that failed, for the maker and the approver. */
	public PriceTestRun run() {
		return run;
	}

}
