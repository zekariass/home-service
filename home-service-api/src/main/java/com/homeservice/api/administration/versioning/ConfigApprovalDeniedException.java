package com.homeservice.api.administration.versioning;

/**
 * Thrown by a {@link ConfigApprovalAuthority} when an actor may not approve a configuration
 * version.
 */
public class ConfigApprovalDeniedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ConfigApprovalDeniedException(String message) {
		super(message);
	}

}
