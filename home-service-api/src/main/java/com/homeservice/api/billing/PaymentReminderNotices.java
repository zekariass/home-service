package com.homeservice.api.billing;

import java.math.RoundingMode;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.NotificationRequest;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.TemplateArgument;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;

/**
 * Sends the payment reminders before an invoice's due date (Design §6.3: "configurable reminders
 * before each cycle's payment is due"; Plan P1.R1) to the payer, through the communications module:
 * notification type {@value #TYPE}, on the channels the payer enabled, with the agreement's
 * reference, the invoice number, what is still owed, its currency, and the due date and time in the
 * service location's time zone. A reminder never authorises a charge.
 * <p>
 * Runs after the reminder timer's commit, in the event's market. The dispatch is idempotent per
 * reminder event, so a redelivered event sends once; each reminder of an invoice is its own event.
 * Nothing is sent for an invoice that was settled, voided or written off in the meantime, that is
 * due or overdue already, or whose due time has passed. The texts
 * are each market's notification templates (seeded by billing's market migrations).
 * <p>
 * Each reminder carries a direct link to checkout ({@code paymentLink}): a signed, single-invoice
 * payment link ({@link PaymentLinkService#createReminderLink(UUID, Instant)}) that expires when the
 * invoice's grace period ends (decided by the owner, 2027-01-01, PR #128 open question 4). Its URL
 * holds the link's token: it goes into the notification's arguments only, never into an event or
 * a log. The rendered text, with the URL, is kept on the delivery record until the delivery is sent
 * or fails, and then erased (communications' {@code NotificationDeliveryEntity}). The link and the
 * dispatch happen once per reminder event ({@link ProcessedEvents}), so a redelivered event makes
 * no second link. No reminder goes out while a combined payment holds the invoice: the customer is
 * paying it. The listener then fails without recording the event as processed, so the event is
 * resubmitted later (with the outbox's backoff): once the combined payment has paid the invoice,
 * nothing is sent; if it failed or expired, the reminder goes out then, while the due time is
 * still ahead.
 */
@Component
class PaymentReminderNotices {

	static final String TYPE = "billing.payment-reminder";

	/** The consumer name of this listener in {@link ProcessedEvents}. */
	static final String CONSUMER = "billing.payment-reminder-notice";

	private final InvoiceService invoices;

	private final AgreementService agreements;

	private final NotificationService notifications;

	private final CurrencyDefinitions currencies;

	private final Clock clock;

	private final PaymentLinkService links;

	private final ProcessedEvents processed;

	PaymentReminderNotices(InvoiceService invoices, AgreementService agreements, NotificationService notifications,
			CurrencyDefinitions currencies, Clock clock, PaymentLinkService links, ProcessedEvents processed) {
		this.links = links;
		this.processed = processed;
		this.invoices = invoices;
		this.agreements = agreements;
		this.notifications = notifications;
		this.currencies = currencies;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(InvoicePaymentReminderDue event) {
		handle(event);
	}

	/** The listener's work, in the caller's transaction and market. */
	void handle(InvoicePaymentReminderDue event) {
		this.processed.processOnce(CONSUMER, event, () -> remind(event));
	}

	private void remind(InvoicePaymentReminderDue event) {
		InvoiceView invoice = this.invoices.get(event.invoiceId());
		// As InvoiceService.remind decides it: before the due date only, so a late or resubmitted
		// event never sends "due on" a date that has passed.
		boolean beforeDue = invoice.status() == InvoiceStatus.ISSUED || invoice.status() == InvoiceStatus.PARTLY_PAID;
		if (!beforeDue || !invoice.balance().isPositive() || !event.dueAt().isAfter(this.clock.instant())) {
			return;
		}
		URI link;
		try {
			link = this.links.createReminderLink(invoice.id(), Objects.requireNonNull(invoice.overdueAt(), "overdueAt"))
				.url();
		}
		catch (PaymentCheckoutConflictException paying) {
			// A combined payment holds the invoice (or it was settled just now): try again later,
			// without consuming the event.
			throw new ReminderDeferredException(invoice.id(), paying);
		}
		AgreementView agreement = this.agreements.get(invoice.agreementId());
		Money owed = invoice.balance();
		int decimals = this.currencies.require(owed.currency()).exponent();
		ZonedDateTime due = event.dueAt().atZone(agreement.timeZone());
		this.notifications.dispatch(new NotificationRequest(event.eventId(), TYPE,
				Recipient.customer(invoice.payerCustomerId()), null,
				Map.of("reference", TemplateArgument.text(agreement.reference()), "invoiceNumber",
						TemplateArgument.text(Objects.requireNonNull(invoice.number(), "number")), "amount",
						TemplateArgument.text(owed.amount().setScale(decimals, RoundingMode.UNNECESSARY).toPlainString()),
						"currency", TemplateArgument.text(owed.currency()), "dueDate",
						TemplateArgument.date(due.toLocalDate()), "dueTime", TemplateArgument.time(due.toLocalTime()),
						"paymentLink", TemplateArgument.text(Objects.requireNonNull(link, "url").toString()))));
	}

	/** The reminder waits: its event is resubmitted later, not recorded as processed. */
	static final class ReminderDeferredException extends RuntimeException {

		ReminderDeferredException(UUID invoiceId, Throwable cause) {
			super("Payment reminder for invoice " + invoiceId + " deferred: a payment holds it", cause);
		}

	}

}
