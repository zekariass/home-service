package com.homeservice.api.administration.versioning;

/**
 * Thrown when a configuration version does not exist in the current market, or belongs to
 * another {@link ConfigType}.
 */
public class ConfigVersionNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public ConfigVersionNotFoundException(String message) {
		super(message);
	}

}
