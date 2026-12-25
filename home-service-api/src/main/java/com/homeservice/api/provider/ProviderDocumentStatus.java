package com.homeservice.api.provider;

/** Where a document is in its review (provider.yaml "Provider document"). */
public enum ProviderDocumentStatus {

	AWAITING_FILES,

	PENDING_REVIEW,

	VERIFIED,

	REJECTED,

	EXPIRED,

	SUPERSEDED,

	WITHDRAWN,

	REVOKED;

	/** Open: not yet decided, so withdrawn when the record is offboarded or closed. */
	public boolean isOpen() {
		return this == AWAITING_FILES || this == PENDING_REVIEW;
	}

}
