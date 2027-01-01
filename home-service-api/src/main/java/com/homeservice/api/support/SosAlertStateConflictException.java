package com.homeservice.api.support;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: the SOS alert's status does not allow this (for example it is already RESOLVED); retrying does not help. */
public class SosAlertStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:sos-alert-state-conflict";

	/** With the transition table's rejection as its cause. */
	public SosAlertStateConflictException(Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The SOS alert's status does not allow this.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("SOS alert status conflict");
		return problem;
	}

}
