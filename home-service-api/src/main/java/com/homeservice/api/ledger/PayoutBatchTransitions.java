package com.homeservice.api.ledger;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The payout batch state machine (ledger.yaml, PAYOUT BATCH STATES; Design §9.2 maker-checker,
 * §8.5). A batch is created PENDING_APPROVAL by its maker; a checker, never the maker (checked
 * before the table, and by the database's CHECK {@code ledger_payout_batches_checker_not_maker}),
 * approves or rejects it. No row leaves PENDING_APPROVAL except APPROVE and REJECT, so no batch is
 * started, exported or paid without a second approver.
 *
 * <pre>
 * | From             | Event    | Guard            | To         | Allowed actors |
 * |------------------|----------|------------------|------------|----------------|
 * | PENDING_APPROVAL | APPROVE  |                  | APPROVED   | STAFF          |
 * | PENDING_APPROVAL | REJECT   | note-given       | REJECTED   | STAFF          |
 * | APPROVED         | START    |                  | PROCESSING | STAFF, SYSTEM  |
 * | APPROVED         | CANCEL   | note-given       | CANCELLED  | STAFF          |
 * | PROCESSING       | COMPLETE | every-item-final | COMPLETED  | SYSTEM         |
 * </pre>
 *
 * START is STAFF for a BANK_FILE batch (its first export, never by the maker) and SYSTEM for a
 * transfer channel (P1.F2-2). CANCEL is only for a BANK_FILE batch never exported: the service
 * checks the channel and the export before the table.
 */
public final class PayoutBatchTransitions {

	/** The record type of payout batches in the status history and the audit log. */
	public static final String RECORD_TYPE = "ledger.payout-batch";

	/** A rejection or a cancellation needs a note, which stays on the batch. */
	public static final Guard<Context> NOTE_GIVEN = Guard.of("note-given",
			context -> context.note() != null && !context.note().isBlank());

	/** The batch completes only when no item is PENDING or SENT any more. */
	public static final Guard<Context> EVERY_ITEM_FINAL = Guard.of("every-item-final", Context::everyItemFinal);

	public static final TransitionTable<PayoutBatchStatus, PayoutBatchEvent, Context> TABLE = TransitionTable
		.builder(RECORD_TYPE, PayoutBatchStatus.class, PayoutBatchEvent.class, Context.class)
		.transition(PayoutBatchStatus.PENDING_APPROVAL, PayoutBatchEvent.APPROVE, PayoutBatchStatus.APPROVED)
		.allowedActors(STAFF)
		.add()
		.transition(PayoutBatchStatus.PENDING_APPROVAL, PayoutBatchEvent.REJECT, PayoutBatchStatus.REJECTED)
		.allowedActors(STAFF)
		.guard(NOTE_GIVEN)
		.add()
		.transition(PayoutBatchStatus.APPROVED, PayoutBatchEvent.START, PayoutBatchStatus.PROCESSING)
		.allowedActors(STAFF, SYSTEM)
		.add()
		.transition(PayoutBatchStatus.APPROVED, PayoutBatchEvent.CANCEL, PayoutBatchStatus.CANCELLED)
		.allowedActors(STAFF)
		.guard(NOTE_GIVEN)
		.add()
		.transition(PayoutBatchStatus.PROCESSING, PayoutBatchEvent.COMPLETE, PayoutBatchStatus.COMPLETED)
		.allowedActors(SYSTEM)
		.guard(EVERY_ITEM_FINAL)
		.add()
		.build();

	/**
	 * What the guards read.
	 * @param note the checker's or canceller's note, if any
	 * @param everyItemFinal whether every item of the batch is PAID, FAILED or CANCELLED
	 */
	public record Context(@Nullable String note, boolean everyItemFinal) {

	}

	private PayoutBatchTransitions() {
	}

}
