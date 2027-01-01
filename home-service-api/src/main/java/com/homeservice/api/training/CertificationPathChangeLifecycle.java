package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The certification path change status domain (training.yaml, "Status domains"; Q1, decided by the
 * owner on 2026-12-31: "path changes need a second approver, because they change pay"). Created
 * PENDING_APPROVAL by the staff member who proposes it; approved only by another staff member
 * (MAKER-CHECKER); rejected by any staff member with the permission, its proposer included, which
 * withdraws it. The service checks the guard first and answers a proposer's approval with 403, so
 * the guard holds whenever the table is reached through it.
 */
public final class CertificationPathChangeLifecycle {

	/** The record type of certification path changes in the status history. */
	public static final String RECORD_TYPE = "training.certification-path-change";

	/** The event of a change's first history entry. */
	public static final String PROPOSED_EVENT = "PROPOSE";

	public enum Event {

		APPROVE, REJECT

	}

	/** @param approverIsNotMaker the staff member approving is not the one who proposed the change */
	public record Context(boolean approverIsNotMaker) {

	}

	public static final Guard<Context> APPROVER_IS_NOT_MAKER = Guard.of("approver-is-not-maker",
			Context::approverIsNotMaker);

	public static final TransitionTable<CertificationPathChangeStatus, Event, Context> TABLE = TransitionTable
		.builder("training-certification-path-change", CertificationPathChangeStatus.class, Event.class,
				Context.class)
		.transition(CertificationPathChangeStatus.PENDING_APPROVAL, Event.APPROVE,
				CertificationPathChangeStatus.APPROVED)
		.allowedActors(ActorType.STAFF)
		.guard(APPROVER_IS_NOT_MAKER)
		.add()
		.transition(CertificationPathChangeStatus.PENDING_APPROVAL, Event.REJECT,
				CertificationPathChangeStatus.REJECTED)
		.allowedActors(ActorType.STAFF)
		.add()
		.build();

	private CertificationPathChangeLifecycle() {
	}

}
