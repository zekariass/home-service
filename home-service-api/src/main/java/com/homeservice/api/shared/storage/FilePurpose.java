package com.homeservice.api.shared.storage;

/**
 * What a file is for. Each purpose has its own upload rules (allowed content types, maximum size
 * and minimum classification), configured under {@code home-service.storage.purposes}. Add a
 * purpose here together with its configuration; the application refuses to start if a purpose
 * has no rules.
 */
public enum FilePurpose {

	/** A provider's national ID or equivalent (Design §7.2, §7.3 step 4). */
	PROVIDER_IDENTITY_DOCUMENT,

	/** A provider's police clearance certificate (Design §7.3 step 6). */
	POLICE_CLEARANCE,

	/** A provider's health certificate, where required (Design §7.2, §7.3 step 7). */
	HEALTH_CERTIFICATE,

	/** Evidence that a visit was completed, where configured (Design §7.2). */
	COMPLETION_PHOTO

}
