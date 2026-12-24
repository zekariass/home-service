package com.homeservice.api.administration.versioning;

/**
 * Thrown when a {@link ConfigBundle} cannot be read or imported: malformed, an unknown format, a
 * content hash that does not match its content, or a type, schema version or market that does not
 * match the target.
 */
public class InvalidConfigBundleException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public InvalidConfigBundleException(String message) {
		super(message);
	}

	public InvalidConfigBundleException(String message, Throwable cause) {
		super(message, cause);
	}

}
