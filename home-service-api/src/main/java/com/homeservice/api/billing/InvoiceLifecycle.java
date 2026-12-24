package com.homeservice.api.billing;

import static com.homeservice.api.shared.statemachine.ActorType.GATEWAY;
import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The invoice's transition table (Design §8.5, §10.11): its statuses are about the invoice only.
 * <pre>
 * | From                              | Event               | Guard                   | To          | Side effects             | Actors                 |
 * | DRAFT                             | ISSUE               |                         | ISSUED      | schedule-payment-timers  | STAFF, SYSTEM          |
 * | DRAFT                             | DISCARD             |                         | VOID        |                          | STAFF, SYSTEM          |
 * | ISSUED                            | BECOME_DUE          |                         | DUE         |                          | SYSTEM                 |
 * | ISSUED, DUE, PARTLY_PAID          | BECOME_OVERDUE      |                         | OVERDUE     |                          | SYSTEM                 |
 * | ISSUED, DUE                       | RECORD_PART_PAYMENT | balance-remaining       | PARTLY_PAID |                          | SYSTEM, GATEWAY        |
 * | ISSUED, DUE, OVERDUE, PARTLY_PAID | SETTLE              | settled-with-payment    | PAID        | cancel-payment-timers    | STAFF, SYSTEM, GATEWAY |
 * | ISSUED, DUE, OVERDUE              | CANCEL_BY_CREDIT    | settled-by-credit-alone | VOID        | cancel-payment-timers    | STAFF, SYSTEM          |
 * | OVERDUE                           | WRITE_OFF           |                         | WRITTEN_OFF | cancel-payment-timers    | STAFF                  |
 * </pre>
 * The timers move an invoice to due and overdue ({@code BillingTimerHandlers}). A payment that
 * leaves something owed on an invoice that is already partly paid or overdue changes no status: the
 * amounts show it. An overdue invoice stays overdue until it is settled, credited in full or written
 * off. {@code ISSUED -> OVERDUE} exists because the due and overdue timers of an invoice with no
 * grace period are due at the same instant and may run in either order.
 * <p>
 * Settling, voiding and writing off cancel the invoice's reminder, due and overdue timers
 * (Plan P0.26: "a reminder timer ... is cancelled when the invoice is paid").
 * <p>
 * Staff record no payments until a manual payment flow exists ({@code InvoiceService}, open
 * question 13), so a part payment is the gateway's or the system's. {@code SETTLE} keeps staff: a
 * staff credit note settles a part-paid invoice.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open questions 4, 5 and 9):
 * an invoice credited in full with nothing paid is built as void, and one settled partly by credit
 * and partly by payment as paid; writing off is built for staff only, without maker-checker
 * approval, from overdue only; what happens to a payment that arrives after a write-off, and to a
 * paid invoice whose payment is reversed (refund, chargeback), is not decided and not built (a
 * payment cannot be allocated to it).
 */
final class InvoiceLifecycle {

	/**
	 * What the guards read: the invoice's amounts after the change being applied.
	 * @param settled whether nothing is owed any more (total minus credit notes minus payments is
	 * zero or less)
	 * @param anythingPaid whether any payment has been allocated to it
	 */
	record Context(boolean settled, boolean anythingPaid) {

		/** A context for events that read no amounts. */
		static final Context NONE = new Context(false, false);

	}

	static final Guard<Context> BALANCE_REMAINING = Guard.of("balance-remaining",
			context -> !context.settled() && context.anythingPaid());

	static final Guard<Context> SETTLED_WITH_PAYMENT = Guard.of("settled-with-payment",
			context -> context.settled() && context.anythingPaid());

	static final Guard<Context> SETTLED_BY_CREDIT_ALONE = Guard.of("settled-by-credit-alone",
			context -> context.settled() && !context.anythingPaid());

	/** Schedule the reminder, due-date and grace-period timers. */
	static final SideEffect SCHEDULE_PAYMENT_TIMERS = SideEffect.named("schedule-payment-timers");

	/** Cancel the reminder, due-date and grace-period timers. */
	static final SideEffect CANCEL_PAYMENT_TIMERS = SideEffect.named("cancel-payment-timers");

	static final TransitionTable<InvoiceStatus, InvoiceEvent, Context> TABLE = TransitionTable
		.builder("billing.invoice", InvoiceStatus.class, InvoiceEvent.class, Context.class)
		.transition(InvoiceStatus.DRAFT, InvoiceEvent.ISSUE, InvoiceStatus.ISSUED)
		.allowedActors(STAFF, SYSTEM)
		.sideEffects(SCHEDULE_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.DRAFT, InvoiceEvent.DISCARD, InvoiceStatus.VOID)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(InvoiceStatus.ISSUED, InvoiceEvent.BECOME_DUE, InvoiceStatus.DUE)
		.allowedActors(SYSTEM)
		.add()
		.transition(InvoiceStatus.ISSUED, InvoiceEvent.BECOME_OVERDUE, InvoiceStatus.OVERDUE)
		.allowedActors(SYSTEM)
		.add()
		.transition(InvoiceStatus.DUE, InvoiceEvent.BECOME_OVERDUE, InvoiceStatus.OVERDUE)
		.allowedActors(SYSTEM)
		.add()
		.transition(InvoiceStatus.PARTLY_PAID, InvoiceEvent.BECOME_OVERDUE, InvoiceStatus.OVERDUE)
		.allowedActors(SYSTEM)
		.add()
		.transition(InvoiceStatus.ISSUED, InvoiceEvent.RECORD_PART_PAYMENT, InvoiceStatus.PARTLY_PAID)
		.allowedActors(SYSTEM, GATEWAY)
		.guard(BALANCE_REMAINING)
		.add()
		.transition(InvoiceStatus.DUE, InvoiceEvent.RECORD_PART_PAYMENT, InvoiceStatus.PARTLY_PAID)
		.allowedActors(SYSTEM, GATEWAY)
		.guard(BALANCE_REMAINING)
		.add()
		.transition(InvoiceStatus.ISSUED, InvoiceEvent.SETTLE, InvoiceStatus.PAID)
		.allowedActors(STAFF, SYSTEM, GATEWAY)
		.guard(SETTLED_WITH_PAYMENT)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.DUE, InvoiceEvent.SETTLE, InvoiceStatus.PAID)
		.allowedActors(STAFF, SYSTEM, GATEWAY)
		.guard(SETTLED_WITH_PAYMENT)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.OVERDUE, InvoiceEvent.SETTLE, InvoiceStatus.PAID)
		.allowedActors(STAFF, SYSTEM, GATEWAY)
		.guard(SETTLED_WITH_PAYMENT)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.PARTLY_PAID, InvoiceEvent.SETTLE, InvoiceStatus.PAID)
		.allowedActors(STAFF, SYSTEM, GATEWAY)
		.guard(SETTLED_WITH_PAYMENT)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.ISSUED, InvoiceEvent.CANCEL_BY_CREDIT, InvoiceStatus.VOID)
		.allowedActors(STAFF, SYSTEM)
		.guard(SETTLED_BY_CREDIT_ALONE)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.DUE, InvoiceEvent.CANCEL_BY_CREDIT, InvoiceStatus.VOID)
		.allowedActors(STAFF, SYSTEM)
		.guard(SETTLED_BY_CREDIT_ALONE)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.OVERDUE, InvoiceEvent.CANCEL_BY_CREDIT, InvoiceStatus.VOID)
		.allowedActors(STAFF, SYSTEM)
		.guard(SETTLED_BY_CREDIT_ALONE)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.transition(InvoiceStatus.OVERDUE, InvoiceEvent.WRITE_OFF, InvoiceStatus.WRITTEN_OFF)
		.allowedActors(STAFF)
		.sideEffects(CANCEL_PAYMENT_TIMERS)
		.add()
		.build();

	private InvoiceLifecycle() {
	}

}
