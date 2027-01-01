package com.homeservice.api.ledger;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;

import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The reversal request state machine (ledger.yaml, REVERSAL; Design §9.2 maker-checker, §8.5). A
 * request is created PENDING_APPROVAL by its maker; a checker, never the maker (checked before the
 * table, and by the database), approves or rejects it.
 *
 * <pre>
 * | From             | Event   | Guard      | To       | Allowed actors |
 * |------------------|---------|------------|----------|----------------|
 * | PENDING_APPROVAL | APPROVE |            | APPROVED | STAFF          |
 * | PENDING_APPROVAL | REJECT  | note-given | REJECTED | STAFF          |
 * </pre>
 */
public final class EarningReversalTransitions {

	/** The record type of reversal requests in the status history. */
	public static final String RECORD_TYPE = "ledger.earning-reversal";

	/** A rejection needs the checker's note (ledger.yaml, decideAdminEarningReversal). */
	public static final Guard<Context> NOTE_GIVEN = Guard.of("note-given",
			context -> context.note() != null && !context.note().isBlank());

	public static final TransitionTable<EarningReversalStatus, EarningReversalEvent, Context> TABLE = TransitionTable
		.builder(RECORD_TYPE, EarningReversalStatus.class, EarningReversalEvent.class, Context.class)
		.transition(EarningReversalStatus.PENDING_APPROVAL, EarningReversalEvent.APPROVE, EarningReversalStatus.APPROVED)
		.allowedActors(STAFF)
		.add()
		.transition(EarningReversalStatus.PENDING_APPROVAL, EarningReversalEvent.REJECT, EarningReversalStatus.REJECTED)
		.allowedActors(STAFF)
		.guard(NOTE_GIVEN)
		.add()
		.build();

	/**
	 * What the guards read.
	 * @param note the checker's note, if any
	 */
	public record Context(@org.jspecify.annotations.Nullable String note) {

	}

	private EarningReversalTransitions() {
	}

}
