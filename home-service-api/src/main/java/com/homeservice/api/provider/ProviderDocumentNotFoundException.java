package com.homeservice.api.provider;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * No provider document (or file of it) with this ID in the current market, or one the caller may
 * not know exists: a vetting document without {@code provider.view-vetting-details} (Q25).
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No provider document with this ID in this market.")
public class ProviderDocumentNotFoundException extends RuntimeException {

	public ProviderDocumentNotFoundException(UUID id) {
		super("No provider document or document file " + id);
	}

}
