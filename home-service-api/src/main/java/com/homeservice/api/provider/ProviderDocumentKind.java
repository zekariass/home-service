package com.homeservice.api.provider;

import com.homeservice.api.shared.storage.FilePurpose;

/**
 * The documents of Design §7.2 and §7.3, matching P0.16's file purposes. POLICE_CLEARANCE and
 * HEALTH_CERTIFICATE are vetting documents (provider.yaml Q25, Q27).
 * OPEN-QUESTION (P1.B0-C, Q5; https://github.com/zekariass/home-service/pull/44): which document
 * types each market needs. Placeholder: these three kinds everywhere.
 */
public enum ProviderDocumentKind {

	IDENTITY_DOCUMENT(FilePurpose.PROVIDER_IDENTITY_DOCUMENT),

	POLICE_CLEARANCE(FilePurpose.POLICE_CLEARANCE),

	HEALTH_CERTIFICATE(FilePurpose.HEALTH_CERTIFICATE);

	private final FilePurpose purpose;

	ProviderDocumentKind(FilePurpose purpose) {
		this.purpose = purpose;
	}

	/** The file storage purpose of the document's files. */
	public FilePurpose purpose() {
		return this.purpose;
	}

	/** A vetting document: withheld without the vetting permission. */
	public boolean isVetting() {
		return this != IDENTITY_DOCUMENT;
	}

}
