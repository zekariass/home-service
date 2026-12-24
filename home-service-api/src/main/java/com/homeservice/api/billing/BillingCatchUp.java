package com.homeservice.api.billing;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementStatusChanged;
import com.homeservice.api.shared.events.ProcessedEvents;

/**
 * Resumes an agreement's billing schedule once the agreement is confirmed ({@code AWAITING_PAYMENT}
 * to {@code ACTIVE} or {@code TRIAL}), whoever confirmed it: billing when the first invoice is paid
 * ({@code AgreementActivation}), or staff, the system or a gateway through the scheduling module.
 * Later periods wait while the agreement awaits its first payment, and their issue timers may have
 * fired meanwhile, so without this the schedule would wait for good. After the confirmation's
 * transaction commits, in its own transaction, once per event.
 */
@Component
class BillingCatchUp {

	static final String CONSUMER = "billing.agreement-confirmed-catch-up";

	private final BillingService billing;

	private final ProcessedEvents processed;

	BillingCatchUp(BillingService billing, ProcessedEvents processed) {
		this.billing = billing;
		this.processed = processed;
	}

	@ApplicationModuleListener
	void on(AgreementStatusChanged event) {
		if (event.from() == AgreementStatus.AWAITING_PAYMENT
				&& (event.to() == AgreementStatus.ACTIVE || event.to() == AgreementStatus.TRIAL)) {
			this.processed.processOnce(CONSUMER, event,
					() -> this.billing.catchUpAfterConfirmation(event.agreementId()));
		}
	}

}
