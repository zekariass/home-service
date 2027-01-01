package com.homeservice.api.billing;

import java.math.RoundingMode;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.Objects;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.NotificationRequest;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.TemplateArgument;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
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
 * Nothing is sent for an invoice that was settled, voided or written off in the meantime. The texts
 * are each market's notification templates (seeded by billing's market migrations).
 * <p>
 * OPEN-QUESTION (Plan P1.R1-1, https://github.com/zekariass/home-service/pull/128, open question
 * 4): the design's "direct link to checkout" is not in the reminder yet. A payment link's URL carries
 * its token ({@code PaymentLinkService.createReminderLink}), and dispatch stores the rendered text
 * until it is sent, so the link waits for a way to pass the URL to the channel at send time only.
 * The customer pays in the app or on the website meanwhile.
 */
@Component
class PaymentReminderNotices {

	static final String TYPE = "billing.payment-reminder";

	private final InvoiceService invoices;

	private final AgreementService agreements;

	private final NotificationService notifications;

	private final CurrencyDefinitions currencies;

	PaymentReminderNotices(InvoiceService invoices, AgreementService agreements, NotificationService notifications,
			CurrencyDefinitions currencies) {
		this.invoices = invoices;
		this.agreements = agreements;
		this.notifications = notifications;
		this.currencies = currencies;
	}

	@ApplicationModuleListener
	void on(InvoicePaymentReminderDue event) {
		InvoiceView invoice = this.invoices.get(event.invoiceId());
		if (!invoice.status().acceptsPayment() || !invoice.balance().isPositive()) {
			return;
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
						TemplateArgument.date(due.toLocalDate()), "dueTime", TemplateArgument.time(due.toLocalTime()))));
	}

}
