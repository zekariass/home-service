package com.homeservice.api.fulfilment;

/**
 * An action the signed-in provider can take on the visit now (fulfilment.yaml VisitAction), computed
 * from the state, the windows and their role: a hint for the app, every action is checked again.
 * P1.E1a never offers {@link #ADD_COMPLETION_PHOTO} (no service is configured for completion photos,
 * Q9) or {@link #REPORT_NO_ACCESS} (no-access reports come with P1.E1b).
 */
public enum VisitAction {

	DEPART, CHECK_IN, START, ADD_COMPLETION_PHOTO, COMPLETE, REPORT_NO_ACCESS

}
