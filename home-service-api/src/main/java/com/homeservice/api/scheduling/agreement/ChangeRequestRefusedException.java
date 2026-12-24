package com.homeservice.api.scheduling.agreement;

import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A change request that cannot be recorded or applied, with the {@link #reason() reason}. The API
 * answers 409. A request whose decision the transition table rejects throws
 * {@link com.homeservice.api.shared.statemachine.TransitionRejectedException} instead.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The change request is not possible.")
public class ChangeRequestRefusedException extends RuntimeException {

	private final Reason reason;

	public ChangeRequestRefusedException(Reason reason, String message) {
		super(message);
		this.reason = Objects.requireNonNull(reason, "reason");
	}

	public Reason reason() {
		return this.reason;
	}

	/** Why a change request is refused. */
	public enum Reason {

		/** The kind does not apply to this kind of agreement (see {@link ChangeRequestKind}). */
		KIND_NOT_FOR_AGREEMENT,

		/** The actor may not ask for this kind (an extension comes from the provider or staff). */
		REQUESTER_NOT_ALLOWED,

		/** The agreement is completed or cancelled, or (for a pause) not active. */
		AGREEMENT_NOT_OPEN,

		/** The occurrence is no longer scheduled (or, for an extension, open). */
		OCCURRENCE_NOT_CHANGEABLE,

		/** The agreement's policy does not allow it now. */
		NOT_ALLOWED_BY_POLICY,

		/** An open request of the same kind for the same target exists. */
		ALREADY_REQUESTED,

		/** The new time or schedule is not possible: in the past, too soon to change, or no change. */
		INVALID_TIME,

		/**
		 * A pause longer than the maximum (alone, or with the pauses it touches), overlapping another
		 * pause, or already over.
		 */
		INVALID_PAUSE,

		/** A scope change of a one-time order whose occurrence is locked: reschedule it instead. */
		OCCURRENCE_LOCKED,

		/** The request's decision time ({@code expiresAt}) has passed: it expires, undecided. */
		EXPIRED,

		/** A price not in the agreement's currency, or finer than that currency allows. */
		INVALID_PRICE,

		/** A customer who is not the agreement's payer. */
		NOT_A_PARTY,

		/** A reschedule onto the start of another open visit of the agreement, or of one its schedule plans. */
		SLOT_TAKEN

	}

}
