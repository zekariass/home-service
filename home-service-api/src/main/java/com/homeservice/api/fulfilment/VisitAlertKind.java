package com.homeservice.api.fulfilment;

/**
 * What a visit alert is about (fulfilment.yaml VisitAlertKind). P1.E1a raises the late check-in and
 * check-in code alerts; NO_ACCESS_REPORTED and NO_ACCESS_CHARGE_UNDECIDED come with the no-access
 * reports (P1.E1b).
 */
public enum VisitAlertKind {

	LATE_CHECK_IN, CHECK_IN_NEEDS_VERIFICATION, CHECK_IN_CODE_LOCKED, CHECK_IN_CODE_DISABLED,
	PROVIDER_CODE_LIMIT_REACHED, CHECK_IN_AFTER_WRONG_CODES, NO_ACCESS_REPORTED, NO_ACCESS_CHARGE_UNDECIDED

}
