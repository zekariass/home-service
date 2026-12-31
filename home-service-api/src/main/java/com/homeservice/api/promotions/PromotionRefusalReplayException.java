package com.homeservice.api.promotions;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The stored answer of a first request with this Idempotency-Key that was refused (fulfilment.yaml
 * IdempotencyKey): the same status, problem type, title, detail and properties.
 */
public class PromotionRefusalReplayException extends ErrorResponseException {

	PromotionRefusalReplayException(ProblemDetail problem) {
		super(HttpStatusCode.valueOf(problem.getStatus()), problem, null);
	}

	@Override
	public String getMessage() {
		return "Replayed refusal " + getBody().getStatus() + " " + getBody().getType();
	}

}
