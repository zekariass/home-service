package com.homeservice.api.booking.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A FormAnswersChange that names a question in both {@code set} and {@code remove}, or has a
 * {@code null} in {@code remove}: malformed (contract FormAnswersChange: "a question in both is a
 * 400"). Answered with 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "A question is named in both set and remove, or remove holds null.")
class InvalidAnswersChangeException extends RuntimeException {

	InvalidAnswersChangeException() {
		super("A question is named in both set and remove, or remove holds null");
	}

}
