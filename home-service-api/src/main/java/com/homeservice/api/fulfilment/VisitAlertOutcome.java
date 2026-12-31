package com.homeservice.api.fulfilment;

import java.util.EnumSet;
import java.util.Set;

/**
 * How a visit alert ended (fulfilment.yaml VisitAlertOutcome): by the system (the first eight), or
 * by staff with an outcome the alert's kind allows ({@link #allowedForStaff}).
 */
public enum VisitAlertOutcome {

	CHECKED_IN_LATE, CHECK_IN_VERIFIED, CHECK_IN_REJECTED, NO_ACCESS_CONFIRMED, NO_ACCESS_REJECTED,
	NO_ACCESS_WITHDRAWN, MARKED_MISSED, OCCURRENCE_CLOSED, REPLACEMENT_ARRANGED, PROVIDER_ON_THE_WAY,
	CUSTOMER_CONTACTED, FINANCE_REVIEWED, OTHER;

	private static final Set<VisitAlertKind> CODE_ALERTS = EnumSet.of(VisitAlertKind.CHECK_IN_CODE_LOCKED,
			VisitAlertKind.CHECK_IN_CODE_DISABLED, VisitAlertKind.PROVIDER_CODE_LIMIT_REACHED,
			VisitAlertKind.CHECK_IN_AFTER_WRONG_CODES);

	/**
	 * Whether staff may resolve an alert of this kind with this outcome themselves
	 * ({@code resolveAdminVisitAlert}): REPLACEMENT_ARRANGED and PROVIDER_ON_THE_WAY for LATE_CHECK_IN,
	 * CUSTOMER_CONTACTED for the code alerts, FINANCE_REVIEWED only for NO_ACCESS_CHARGE_UNDECIDED, and
	 * OTHER for any kind but NO_ACCESS_CHARGE_UNDECIDED.
	 */
	public boolean allowedForStaff(VisitAlertKind kind) {
		return switch (this) {
			case REPLACEMENT_ARRANGED, PROVIDER_ON_THE_WAY -> kind == VisitAlertKind.LATE_CHECK_IN;
			case CUSTOMER_CONTACTED -> CODE_ALERTS.contains(kind);
			case FINANCE_REVIEWED -> kind == VisitAlertKind.NO_ACCESS_CHARGE_UNDECIDED;
			case OTHER -> kind != VisitAlertKind.NO_ACCESS_CHARGE_UNDECIDED;
			default -> false;
		};
	}

}
