package com.homeservice.api.assignment;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The stored answer of a first request with this Idempotency-Key that was refused (assignment.yaml
 * OFFLINE AND RETRIES: "a retry with the same key and fingerprint gets that answer again"): the same
 * status, problem type and title, and for a 422 the same input errors (pointers and codes). The
 * detail says it is a replay; no other part of the first answer was kept.
 */
public class IdempotentRefusalReplayException extends ErrorResponseException {

	static final String DETAIL = "The first request with this Idempotency-Key was refused; this is that answer again.";

	private final int status;

	private final String type;

	IdempotentRefusalReplayException(int status, String type, String title, List<Map<String, String>> errors) {
		super(HttpStatusCode.valueOf(status), problem(status, type, title, errors), null);
		this.status = status;
		this.type = type;
	}

	@Override
	public String getMessage() {
		return "Replayed refusal " + this.status + " " + this.type;
	}

	private static ProblemDetail problem(int status, String type, String title, List<Map<String, String>> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), DETAIL);
		problem.setType(URI.create(type));
		problem.setTitle(title);
		if (!errors.isEmpty()) {
			problem.setProperty("errors", errors);
		}
		return problem;
	}

}
