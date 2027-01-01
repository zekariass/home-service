package com.homeservice.api.ledger;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * A payout method a provider adds (ledger.yaml PayoutMethodInput). The account number is sensitive:
 * it is stored, put only into a bank file, and never returned, logged or audited.
 *
 * @param channelCode an ENABLED payout channel of the market
 * @param institutionCode one of the channel's institutions, when it has any
 * @param accountName the account holder's name, as the bank or wallet has it
 * @param accountNumber the wallet's phone number or the bank account number
 */
public record NewPayoutMethod(String channelCode, @Nullable String institutionCode, String accountName,
		String accountNumber) {

	public NewPayoutMethod {
		Objects.requireNonNull(channelCode, "channelCode");
		Objects.requireNonNull(accountName, "accountName");
		Objects.requireNonNull(accountNumber, "accountNumber");
	}

	/** Never the account name or number. */
	@Override
	public String toString() {
		return "NewPayoutMethod[channelCode=" + this.channelCode + ", institutionCode=" + this.institutionCode + "]";
	}

}
