package com.homeservice.api.billing;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Pauses a recurring plan's visits when one of its cycle invoices stays unpaid past the grace
 * period, and resumes them when it is paid (Design §6.3; Plan P1.R1): on every move of an invoice to
 * or from {@link InvoiceStatus#OVERDUE}, billing works out the plan's hold again from its invoices
 * ({@link BillingService#holdUnpaidVisits}). After the change's transaction commits, in its own
 * transaction, once per event.
 */
@Component
class UnpaidPlanHolds {

	static final String CONSUMER = "billing.unpaid-plan-hold";

	private final BillingService billing;

	private final ProcessedEvents processed;

	UnpaidPlanHolds(BillingService billing, ProcessedEvents processed) {
		this.billing = billing;
		this.processed = processed;
	}

	@ApplicationModuleListener
	void on(InvoiceStatusChanged event) {
		if (event.to() == InvoiceStatus.OVERDUE || event.from() == InvoiceStatus.OVERDUE) {
			this.processed.processOnce(CONSUMER, event, () -> this.billing.holdUnpaidVisits(event.agreementId()));
		}
	}

}
