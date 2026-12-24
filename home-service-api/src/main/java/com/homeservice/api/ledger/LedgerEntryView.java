package com.homeservice.api.ledger;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * One stored ledger entry: a debit or credit to one account in one transaction.
 *
 * @param transactionId the transaction it belongs to
 * @param lineNo its position in the transaction, from 1
 * @param account the account
 * @param side debit or credit
 * @param amount the amount, positive
 */
public record LedgerEntryView(UUID transactionId, int lineNo, LedgerAccount account, EntrySide side, Money amount) {

	public LedgerEntryView {
		Objects.requireNonNull(transactionId, "transactionId");
		Objects.requireNonNull(account, "account");
		Objects.requireNonNull(side, "side");
		Objects.requireNonNull(amount, "amount");
	}

	/** The amount as it counts towards debits minus credits: positive for a debit. */
	public Money signedAmount() {
		return (this.side == EntrySide.DEBIT) ? this.amount : this.amount.negate();
	}

	/** The entry as a posting line, to compare it with a posting. */
	public PostingLine toLine() {
		return new PostingLine(this.account, this.side, this.amount);
	}

}
