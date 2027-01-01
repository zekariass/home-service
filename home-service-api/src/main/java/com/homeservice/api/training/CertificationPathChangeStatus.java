package com.homeservice.api.training;

/**
 * A certification path change's status (training.yaml CertificationPathChangeStatus, Q1):
 * PENDING_APPROVAL until a second staff member approves it (APPROVED, applied as the next path
 * version) or anyone with the permission rejects it (REJECTED). APPROVED and REJECTED are final.
 */
public enum CertificationPathChangeStatus {

	PENDING_APPROVAL, APPROVED, REJECTED

}
