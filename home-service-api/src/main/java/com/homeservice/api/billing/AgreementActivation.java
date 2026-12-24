package com.homeservice.api.billing;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Confirms an agreement's first payment once its first invoice is paid (the agreement table's
 * {@code CONFIRM_PAYMENT} or {@code START_TRIAL}, "Billing confirms the first payment"). After the
 * payment's transaction commits, in its own transaction, once per event.
 */
@Component
class AgreementActivation {

	static final String CONSUMER = "billing.agreement-first-payment";

	private final BillingService billing;

	private final ProcessedEvents processed;

	AgreementActivation(BillingService billing, ProcessedEvents processed) {
		this.billing = billing;
		this.processed = processed;
	}

	@ApplicationModuleListener
	void on(InvoiceStatusChanged event) {
		if (event.to() == InvoiceStatus.PAID) {
			this.processed.processOnce(CONSUMER, event, () -> this.billing.confirmFirstPayment(event.invoiceId()));
		}
	}

}
