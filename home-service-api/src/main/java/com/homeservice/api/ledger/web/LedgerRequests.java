package com.homeservice.api.ledger.web;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

/**
 * The request bodies of ledger.yaml. Limits are the contract's; a blank text is the services' 422.
 * Their texts are never logged.
 */
final class LedgerRequests {

	private LedgerRequests() {
	}

	/** ledger.yaml AdminEarningHoldInput. */
	record AdminEarningHoldInput(@NotNull @Min(0) Long lockVersion, @NotNull @Size(min = 1, max = 500) String reason) {

		@Override
		public String toString() {
			return "AdminEarningHoldInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** ledger.yaml AdminEarningHoldReleaseInput. */
	record AdminEarningHoldReleaseInput(@NotNull @Min(0) Long lockVersion, @Nullable @Size(max = 500) String note) {

		@Override
		public String toString() {
			return "AdminEarningHoldReleaseInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** ledger.yaml AdminEarningReversalInput. */
	record AdminEarningReversalInput(@NotNull @Min(0) Long lockVersion,
			@NotNull @Size(min = 1, max = 500) String reason) {

		@Override
		public String toString() {
			return "AdminEarningReversalInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** ledger.yaml AdminEarningReversalDecisionInput. */
	record AdminEarningReversalDecisionInput(@NotNull @Min(0) Long lockVersion, @NotNull Decision decision,
			@Nullable @Size(max = 500) String note) {

		@Override
		public String toString() {
			return "AdminEarningReversalDecisionInput[lockVersion=" + this.lockVersion + ", decision=" + this.decision
					+ "]";
		}

	}

	enum Decision {

		APPROVE, REJECT

	}

}
