package com.homeservice.api.billing.payment.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** A malformed checkout or payment-link request, refused before any lookup (400). */
class BadCheckoutRequestException extends ErrorResponseException {

	BadCheckoutRequestException(String detail) {
		super(HttpStatus.BAD_REQUEST, ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail), null);
	}

}
