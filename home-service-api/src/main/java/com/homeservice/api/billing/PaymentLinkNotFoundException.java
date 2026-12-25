package com.homeservice.api.billing;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * No payment link has this token, or the attempt is not on the link's invoice (404). The same body
 * whatever the reason; it never says whether a similar token exists. The message never holds the
 * token.
 */
public class PaymentLinkNotFoundException extends ErrorResponseException {

	public PaymentLinkNotFoundException() {
		super(HttpStatus.NOT_FOUND, ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
				"This payment link is not valid. Check the link you received or ask for a new one."), null);
	}

	@Override
	public String getMessage() {
		return "No such payment link, or no such attempt on its invoice";
	}

}
