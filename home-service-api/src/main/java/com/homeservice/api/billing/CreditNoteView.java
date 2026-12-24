package com.homeservice.api.billing;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * A credit note against an issued invoice (Design §10.11).
 *
 * @param id the credit note's ID
 * @param invoiceId the invoice it reduces
 * @param number its number in the market's credit-note series
 * @param reason why it was issued
 * @param amount how much it takes off the invoice
 * @param issuedAt when it was issued
 * @param issuedBy who issued it (staff or the system)
 */
public record CreditNoteView(UUID id, UUID invoiceId, String number, CreditNoteReason reason, Money amount,
		Instant issuedAt, Actor issuedBy) {

	/** Without the amount. */
	@Override
	public String toString() {
		return "CreditNoteView[id=" + id + ", number=" + number + ", reason=" + reason + "]";
	}

}
