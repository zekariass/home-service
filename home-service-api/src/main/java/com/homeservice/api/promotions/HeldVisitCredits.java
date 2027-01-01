package com.homeservice.api.promotions;

import java.util.UUID;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.BillingScheduleView;
import com.homeservice.api.billing.BillingService;
import com.homeservice.api.billing.HeldVisitsCreditDue;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.money.Money;

/**
 * Service credit for the paid visits of a recurring plan that its unpaid hold took away (decided by
 * the owner, 2027-01-01, PR #128 open question 2; Plan P1.R1-3): for each visit billing names, a
 * HELD_VISIT grant of the plan's per-visit price (the billing schedule's unit price, the agreed
 * price of one visit), ACTIVE at once ({@link ServiceCredits#grantHeldVisit}). Credit only, never
 * cash (CREDITS NEVER BECOME CASH); the paid invoice is not changed.
 * <p>
 * After billing's commit, in the event's market, once per event; the grant's key is the visit, so a
 * visit billing names again (a later event) keeps its one grant. Starts at LOCK ORDER step 3 (the
 * customer's credit account) and takes no billing lock: the schedule is a plain read, and its unit
 * price never changes.
 */
@Component
class HeldVisitCredits {

	static final String CONSUMER = "promotions.held-visit-credits";

	private final BillingService billing;

	private final ServiceCredits credits;

	private final ProcessedEvents processed;

	HeldVisitCredits(BillingService billing, ServiceCredits credits, ProcessedEvents processed) {
		this.billing = billing;
		this.credits = credits;
		this.processed = processed;
	}

	@ApplicationModuleListener
	void on(HeldVisitsCreditDue event) {
		this.processed.processOnce(CONSUMER, event, () -> {
			BillingScheduleView schedule = this.billing.findSchedule(event.agreementId())
				.orElseThrow(() -> new IllegalStateException("Agreement " + event.agreementId() + " has no billing schedule"));
			Money perVisit = schedule.unitPrice();
			for (UUID occurrenceId : event.occurrenceIds()) {
				this.credits.grantHeldVisit(event.customerId(), perVisit, occurrenceId);
			}
		});
	}

}
