/**
 * <b>Billing and payments</b> module.
 * <p>
 * Billing schedules, invoices and credit notes, payment intents and attempts, gateway
 * adapters, routing, webhooks, verification, refunds, recurring collection, payment links and
 * reconciliation (Design §15.2, §10). Today it holds invoicing (P0.26); payments follow in P0.28.
 * <p>
 * <b>Published API</b>, the only types other modules may use: the types in this package.
 * <ul>
 * <li>{@link com.homeservice.api.billing.BillingService}: an agreement's billing schedule
 * (Design §4.3), opened with {@code startBilling} after the agreement is created; it issues one
 * invoice per period (the one-time order, a plan's cycle, a placement's month) and reminds before
 * each is due.</li>
 * <li>{@link com.homeservice.api.billing.InvoiceService}: invoices (Design §10.11), additional
 * charges, credit notes, write-offs, and {@code allocatePayment}, the payment module's entry point
 * for settling one or several invoices with one payment.</li>
 * <li>Their view and request records, the events ({@link com.homeservice.api.billing.InvoiceIssued},
 * {@link com.homeservice.api.billing.InvoiceStatusChanged},
 * {@link com.homeservice.api.billing.InvoicePaymentReminderDue}, ...) and exceptions.</li>
 * </ul>
 * <p>
 * <b>Rules built in</b>: an invoice is numbered only when issued, from its market's gap-free
 * series, and never edited after (the database enforces it); credit notes reduce it; its status
 * moves only through the invoice transition table ({@code InvoiceLifecycle}) with status history;
 * reminders, the due date and the grace period are durable timers, cancelled when it is settled.
 * Each reminder is sent to the payer through the communications module ({@code PaymentReminderNotices}).
 * While one of a recurring plan's cycle invoices after the first is overdue (unpaid past the grace
 * period), the plan's visits from that cycle on are on hold in the scheduling module, and they come
 * back when it is paid ({@code UnpaidPlanHolds}; Design §6.3, Plan P1.R1). The first invoice is the
 * first payment, which confirms the agreement instead.
 * Every value that is a business decision (cycle length, payment terms, grace period, reminder
 * times, numbering format) is configuration, labelled illustrative until the owner decides it.
 * <p>
 * <b>Internal</b>: the package-private types here (the transition table, numbering, period
 * arithmetic, timer handlers, mapping), {@code billing.persistence} and {@code billing.web}. The
 * boundary test ({@code ModularityTests}) fails the build when another module uses them.
 * <p>
 * <b>Market scope.</b> Every published method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one.
 */
@ApplicationModule(displayName = "Billing and payments")
@NullMarked
package com.homeservice.api.billing;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
