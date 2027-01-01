package com.homeservice.api.ledger;

import java.util.Objects;

import com.homeservice.api.shared.money.Money;

/**
 * What the platform owes a provider in one currency, by earning state, plus tips owed and what has
 * been paid out to date (ledger.yaml, BALANCES). A statement of what is owed, never a wallet
 * (Design §10.8).
 *
 * @param currency the currency of every amount
 * @param pending the net of the PENDING earnings, held ones included
 * @param available the net of the AVAILABLE earnings
 * @param inPayout the net of the earnings IN_PAYOUT
 * @param tips tips received and not yet paid out
 * @param paid the net of the earnings paid out to date
 */
public record EarningBalanceView(String currency, Money pending, Money available, Money inPayout, Money tips,
		Money paid) {

	public EarningBalanceView {
		Objects.requireNonNull(currency, "currency");
		Objects.requireNonNull(pending, "pending");
		Objects.requireNonNull(available, "available");
		Objects.requireNonNull(inPayout, "inPayout");
		Objects.requireNonNull(tips, "tips");
		Objects.requireNonNull(paid, "paid");
	}

	/** For logs: the currency only, never the amounts. */
	@Override
	public String toString() {
		return "EarningBalanceView[currency=" + this.currency + "]";
	}

}
