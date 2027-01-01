package com.homeservice.api.billing;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Records the billing events as they are published, synchronously inside the publishing
 * transaction (so also for a transaction that later rolls back), so tests can check that an action
 * published its event. Test-only bean.
 */
@Component
public class BillingEventRecorder {

	private final List<InvoicePaymentReminderDue> reminders = new CopyOnWriteArrayList<>();

	private final List<InvoiceStatusChanged> statusChanges = new CopyOnWriteArrayList<>();

	private final List<HeldVisitsCreditDue> heldVisitCredits = new CopyOnWriteArrayList<>();

	@EventListener
	void on(InvoicePaymentReminderDue event) {
		this.reminders.add(event);
	}

	@EventListener
	void on(InvoiceStatusChanged event) {
		this.statusChanges.add(event);
	}

	@EventListener
	void on(HeldVisitsCreditDue event) {
		this.heldVisitCredits.add(event);
	}

	/** The reminders published for one invoice. */
	public List<InvoicePaymentReminderDue> remindersFor(UUID invoiceId) {
		return this.reminders.stream().filter(event -> event.invoiceId().equals(invoiceId)).toList();
	}

	/** The status changes published for one invoice. */
	public List<InvoiceStatusChanged> statusChangesFor(UUID invoiceId) {
		return this.statusChanges.stream().filter(event -> event.invoiceId().equals(invoiceId)).toList();
	}

	/** The held visits published for service credit for one agreement. */
	public List<HeldVisitsCreditDue> heldVisitCreditsFor(UUID agreementId) {
		return this.heldVisitCredits.stream().filter(event -> event.agreementId().equals(agreementId)).toList();
	}

}
