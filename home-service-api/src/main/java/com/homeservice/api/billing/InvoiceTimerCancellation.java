package com.homeservice.api.billing;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Cancels an invoice's reminder, due and overdue timers once a transition whose row has the
 * {@code cancel-payment-timers} side effect (settling, voiding by credit, writing off) has
 * committed: in its own transaction, once per event.
 * <p>
 * Not in the transition's transaction: a payment or credit note locks the invoice, and a running
 * due or overdue timer holds its timer row and then locks the invoice; cancelling the timers while
 * holding the invoice would take the two locks in the opposite order, and the transactions could
 * deadlock. A timer that fires before this runs finds the invoice in a status it ignores.
 */
@Component
class InvoiceTimerCancellation {

	static final String CONSUMER = "billing.invoice-timer-cancellation";

	private final InvoiceService invoices;

	private final ProcessedEvents processed;

	InvoiceTimerCancellation(InvoiceService invoices, ProcessedEvents processed) {
		this.invoices = invoices;
		this.processed = processed;
	}

	@ApplicationModuleListener
	void on(InvoiceStatusChanged event) {
		boolean cancels = InvoiceLifecycle.TABLE.find(event.from(), event.event())
			.map(row -> row.sideEffects().contains(InvoiceLifecycle.CANCEL_PAYMENT_TIMERS))
			.orElse(false);
		if (cancels) {
			this.processed.processOnce(CONSUMER, event, () -> this.invoices.cancelPaymentTimers(event.invoiceId()));
		}
	}

}
