package com.homeservice.api.assignment;

/**
 * Where a hold on a provider's time is in its lifecycle (assignment.yaml ProviderHoldStatus, STATUS
 * DOMAINS "Hold"). ACTIVE: the time is held. RELEASED: ended by its owner (the offer version was
 * superseded, withdrawn or rejected; the assignment declined, was cancelled or expired). EXPIRED:
 * reached its {@code expiresAt}. CONVERTED: became an assignment offer or a commitment. The last
 * three are final.
 */
public enum ProviderHoldStatus {

	ACTIVE, RELEASED, EXPIRED, CONVERTED

}
