package com.homeservice.api.ledger;

import java.util.Objects;

import com.homeservice.api.shared.money.Money;

/**
 * One line of a posting: an amount debited or credited to an account.
 *
 * @param account the account
 * @param side debit or credit
 * @param amount the amount, positive, in the account's currency
 */
public record PostingLine(LedgerAccount account, EntrySide side, Money amount) {

	public PostingLine {
		Objects.requireNonNull(account, "account");
		Objects.requireNonNull(side, "side");
		Objects.requireNonNull(amount, "amount");
		if (!amount.isPositive()) {
			// Messages name the account type and currency only: amounts and provider IDs never reach logs.
			throw new InvalidPostingException("A posting line's amount must be positive (" + account.type() + ")");
		}
		if (!amount.currency().equals(account.currency())) {
			throw new InvalidPostingException("A posting line in " + amount.currency()
					+ " is not in its account's currency " + account.currency() + " (" + account.type() + ")");
		}
	}

	public static PostingLine debit(LedgerAccount account, Money amount) {
		return new PostingLine(account, EntrySide.DEBIT, amount);
	}

	public static PostingLine credit(LedgerAccount account, Money amount) {
		return new PostingLine(account, EntrySide.CREDIT, amount);
	}

	/** The same amount on the other side, for a reversing entry. */
	public PostingLine reversed() {
		return new PostingLine(this.account, this.side.opposite(), this.amount);
	}

}
