package com.homeservice.api.support;

/**
 * An SOS alert's status (support.yaml SosAlertStatus): OPEN, raised and not taken yet; ACKNOWLEDGED,
 * a staff member is on it; RESOLVED, closed with an outcome, final.
 */
public enum SosAlertStatus {

	OPEN, ACKNOWLEDGED, RESOLVED

}
