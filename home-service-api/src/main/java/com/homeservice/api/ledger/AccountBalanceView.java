package com.homeservice.api.ledger;

import java.util.Objects;

import com.homeservice.api.shared.money.Money;

/**
 * The totals of one account.
 *
 * @param account the account
 * @param debits the sum of its debit entries
 * @param credits the sum of its credit entries
 * @param balance the balance on the account type's normal side: debits minus credits for a
 * debit-normal account, credits minus debits for a credit-normal one
 */
public record AccountBalanceView(LedgerAccount account, Money debits, Money credits, Money balance) {

	public AccountBalanceView {
		Objects.requireNonNull(account, "account");
		Objects.requireNonNull(debits, "debits");
		Objects.requireNonNull(credits, "credits");
		Objects.requireNonNull(balance, "balance");
	}

	/** The totals of an account, with the balance on its normal side. */
	public static AccountBalanceView of(LedgerAccount account, Money debits, Money credits) {
		Money balance = (account.type().normalSide() == EntrySide.DEBIT) ? debits.minus(credits) : credits.minus(debits);
		return new AccountBalanceView(account, debits, credits, balance);
	}

	/** Debits minus credits, whatever the normal side: the account's share of the trial balance. */
	public Money debitsMinusCredits() {
		return this.debits.minus(this.credits);
	}

}
