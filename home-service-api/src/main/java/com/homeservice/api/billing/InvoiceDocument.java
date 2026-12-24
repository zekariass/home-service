package com.homeservice.api.billing;

import java.util.List;
import java.util.Objects;

/**
 * An invoice with the credit notes against it and the payments allocated to it, read in one
 * transaction ({@link InvoiceService#document}), so its amounts and lists agree.
 *
 * @param invoice the invoice with its lines
 * @param creditNotes its credit notes, in number order
 * @param payments the payments allocated to it, oldest first
 */
public record InvoiceDocument(InvoiceView invoice, List<CreditNoteView> creditNotes,
		List<PaymentAllocationView> payments) {

	public InvoiceDocument {
		Objects.requireNonNull(invoice, "invoice");
		creditNotes = List.copyOf(creditNotes);
		payments = List.copyOf(payments);
	}

}
