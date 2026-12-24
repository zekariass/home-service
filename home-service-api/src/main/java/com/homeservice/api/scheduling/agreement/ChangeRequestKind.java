package com.homeservice.api.scheduling.agreement;

import java.util.Set;

/**
 * The kinds of change request (Design §4.3), what each targets, which agreements it applies to,
 * and which policy (P0.22) evaluates it.
 * <ul>
 * <li>{@link #RESCHEDULE}: an occurrence of a one-time order or plan moves to a new time.
 * Rescheduling policy.</li>
 * <li>{@link #SKIP}: an occurrence of a plan does not happen. Cancellation policy (open question 2
 * of https://github.com/zekariass/home-service/pull/31).</li>
 * <li>{@link #PAUSE}: a plan pauses between two local dates, at most the illustrative maximum
 * pause.</li>
 * <li>{@link #EXTENSION}: an occurrence gets more time (Design §6.6). Overtime policy; the
 * customer approves.</li>
 * <li>{@link #SCOPE_CHANGE}: the agreement's schedule (and optionally its agreed price) changes.
 * Regenerates only unlocked future occurrences (Design §15.7).</li>
 * <li>{@link #REPLACEMENT}: the customer asks for another provider on a placement (Design §4.2).
 * Replacement policy.</li>
 * </ul>
 * Shift-level changes to a placement (a reschedule or skip of one shift) are absences and leave,
 * which depend on the employment model (Plan decision D1), so they are not offered yet.
 */
public enum ChangeRequestKind {

	RESCHEDULE(true, Set.of(AgreementKind.ONE_TIME_ORDER, AgreementKind.RECURRING_PLAN)),

	SKIP(true, Set.of(AgreementKind.RECURRING_PLAN)),

	PAUSE(false, Set.of(AgreementKind.RECURRING_PLAN)),

	EXTENSION(true, Set.of(AgreementKind.values())),

	SCOPE_CHANGE(false, Set.of(AgreementKind.values())),

	REPLACEMENT(false, Set.of(AgreementKind.PLACEMENT));

	private final boolean targetsOccurrence;

	private final Set<AgreementKind> agreementKinds;

	ChangeRequestKind(boolean targetsOccurrence, Set<AgreementKind> agreementKinds) {
		this.targetsOccurrence = targetsOccurrence;
		this.agreementKinds = agreementKinds;
	}

	/** Whether the request is about one occurrence (otherwise about the whole agreement). */
	public boolean targetsOccurrence() {
		return this.targetsOccurrence;
	}

	/** Whether the kind applies to an agreement of this kind. */
	public boolean appliesTo(AgreementKind kind) {
		return this.agreementKinds.contains(kind);
	}

	/**
	 * Whether the customer, rather than operations, decides the request: only an extension, whose
	 * charge needs the customer's confirmation (Design §6.6).
	 */
	public boolean decidedByCustomer() {
		return this == EXTENSION;
	}

}
