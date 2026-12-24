package com.homeservice.api.billing;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.shared.events.MarketEvent;

/**
 * A reminder before an invoice's due date (Design §6.3): communications sends it through the
 * channels the payer enabled. A reminder never authorises a charge. Published by the reminder
 * timer only while something is still owed and the invoice is not yet due.
 *
 * @param reminder which reminder this is, from 1 (the earliest)
 * @param dueAt when payment is due
 */
public record InvoicePaymentReminderDue(UUID eventId, UUID marketId, UUID invoiceId, UUID agreementId, int reminder,
		Instant dueAt) implements MarketEvent {

}
