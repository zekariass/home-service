package com.homeservice.api.provider;

/**
 * A section left out of a response because the caller lacks its permission (provider.yaml
 * WithheldSection, Q25).
 */
public enum WithheldSection {

	/** {@code provider.view-vetting-details}: police clearance and health check data. */
	VETTING_DETAILS,

	/** {@code provider.view-identity-documents}: the numbers of identity documents. */
	IDENTITY_DOCUMENT_NUMBERS

}
