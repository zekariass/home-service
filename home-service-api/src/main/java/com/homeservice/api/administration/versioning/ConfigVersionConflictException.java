package com.homeservice.api.administration.versioning;

/**
 * Thrown when a change conflicts with the key's other versions or with a concurrent change: a
 * draft edited by someone else since it was read, a second open draft for the same key, or a
 * publication that would take effect before a version already published.
 */
public class ConfigVersionConflictException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ConfigVersionConflictException(String message) {
		super(message);
	}

	public ConfigVersionConflictException(String message, Throwable cause) {
		super(message, cause);
	}

}
