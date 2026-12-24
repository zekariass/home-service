package com.homeservice.api.administration.versioning;

/**
 * Thrown when a {@link ConfigType} is used that is not registered as a Spring bean, or that
 * differs from the registered type of the same name. Only the registered type decides whether
 * publishing needs approval and how content is validated.
 */
public class UnknownConfigTypeException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	public UnknownConfigTypeException(String message) {
		super(message);
	}

}
