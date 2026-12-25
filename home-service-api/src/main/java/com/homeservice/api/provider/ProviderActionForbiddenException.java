package com.homeservice.api.provider;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The caller lacks a permission that depends on the record or the request, for example the
 * vetting permissions for a vetting stage, or {@code provider.manage-vetting} for a category that
 * needs vetting approval. The same body as every other refusal.
 */
@ResponseStatus(code = HttpStatus.FORBIDDEN,
		reason = "The signed-in user does not have the permission for this action in this market.")
public class ProviderActionForbiddenException extends RuntimeException {

	public ProviderActionForbiddenException(String permission) {
		super("Needs " + permission);
	}

}
