package com.homeservice.api.ledger.web;

import java.time.LocalDate;

import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The payout request bodies of ledger.yaml (PAYOUTS). Limits are the contract's; what the contract
 * answers with a 422 code (a formula-like name, a number not accepted, a blank note) is the
 * services'. Their texts are never logged: {@code toString} shows codes only.
 */
final class PayoutRequests {

	/** ledger.yaml SettingCode. */
	static final String SETTING_CODE = "^[a-z0-9][a-z0-9-]{0,39}$";

	private PayoutRequests() {
	}

	/** ledger.yaml PayoutMethodInput. The account number is write-only. */
	record PayoutMethodInput(@NotNull @Pattern(regexp = SETTING_CODE) String channelCode,
			@Nullable @Pattern(regexp = SETTING_CODE) String institutionCode, @NotNull @Size(max = 100) String accountName,
			@NotNull String accountNumber) {

		@Override
		public String toString() {
			return "PayoutMethodInput[channelCode=" + this.channelCode + ", institutionCode=" + this.institutionCode
					+ "]";
		}

	}

	/** ledger.yaml AdminPayoutBatchInput. */
	record AdminPayoutBatchInput(@NotNull @Pattern(regexp = SETTING_CODE) String channelCode,
			@NotNull LocalDate periodEnd) {

	}

	/** ledger.yaml AdminPayoutBatchDecisionInput. */
	record AdminPayoutBatchDecisionInput(@NotNull @Min(0) Long lockVersion, @NotNull LedgerRequests.Decision decision,
			@Nullable @Size(max = 500) String note) {

		@Override
		public String toString() {
			return "AdminPayoutBatchDecisionInput[lockVersion=" + this.lockVersion + ", decision=" + this.decision + "]";
		}

	}

	/** ledger.yaml AdminPayoutBatchExportInput. */
	record AdminPayoutBatchExportInput(@NotNull @Min(0) Long lockVersion) {

	}

	/** ledger.yaml AdminPayoutBatchCancellationInput. */
	record AdminPayoutBatchCancellationInput(@NotNull @Min(0) Long lockVersion,
			@NotNull @Size(min = 1, max = 500) String note) {

		@Override
		public String toString() {
			return "AdminPayoutBatchCancellationInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** ledger.yaml AdminPayoutBankResultsInput. Never logged or stored whole. */
	record AdminPayoutBankResultsInput(@NotNull @Min(0) Long lockVersion,
			@NotNull @Size(min = 1, max = 1_000_000) String content) {

		@Override
		public String toString() {
			return "AdminPayoutBankResultsInput[lockVersion=" + this.lockVersion + "]";
		}

	}

}
