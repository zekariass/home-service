package com.homeservice.api.training;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The stored answer of a first request with this Idempotency-Key that was refused
 * (fulfilment.yaml IdempotencyKey: "the first final answer is replayed"): the same status, problem
 * type, title, detail and properties as the first answer.
 */
public class TrainingRefusalReplayException extends ErrorResponseException {

	TrainingRefusalReplayException(ProblemDetail problem) {
		super(HttpStatusCode.valueOf(problem.getStatus()), problem, null);
	}

	@Override
	public String getMessage() {
		return "Replayed refusal " + getBody().getStatus() + " " + getBody().getType();
	}

}
