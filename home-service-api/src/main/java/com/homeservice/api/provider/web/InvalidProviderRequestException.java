package com.homeservice.api.provider.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A request that breaks a rule of its schema that Bean Validation cannot state (a field required
 * by another field's value, at least one of two fields). Answered with 400; the message names
 * the rule, never a value.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request does not match its schema.")
class InvalidProviderRequestException extends RuntimeException {

	InvalidProviderRequestException(String rule) {
		super(rule);
	}

}
