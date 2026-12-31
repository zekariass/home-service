package com.homeservice.api.training;

/**
 * A certification award's status (training.yaml CertificationAwardStatus): ACTIVE counts for the
 * provider's level; REVOKED by staff; EXPIRED when its {@code expiresOn} passed (Q6).
 */
public enum CertificationAwardStatus {

	ACTIVE, REVOKED, EXPIRED

}
