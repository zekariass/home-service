package com.homeservice.api.training;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A request that breaks a rule of the contract's schemas that Bean Validation does not check
 * (400): a duplicate in a list of unique items, an option ID that reveals correctness. The
 * message names the rule, never a value from the request.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request is not valid.")
public class InvalidTrainingRequestException extends RuntimeException {

	public InvalidTrainingRequestException(String rule) {
		super(rule);
	}

}
