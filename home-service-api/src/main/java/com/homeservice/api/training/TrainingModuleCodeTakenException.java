package com.homeservice.api.training;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A module of the market already has this code (409
 * {@code urn:home-service:problem:training-module-code-taken}, with {@code moduleId} naming it),
 * so a retried creation never makes a second module.
 */
public class TrainingModuleCodeTakenException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:training-module-code-taken";

	private final UUID moduleId;

	public TrainingModuleCodeTakenException(UUID moduleId) {
		super(HttpStatus.CONFLICT, problem(moduleId), null);
		this.moduleId = moduleId;
	}

	public UUID moduleId() {
		return this.moduleId;
	}

	@Override
	public String getMessage() {
		return "Training module code taken by " + this.moduleId;
	}

	private static ProblemDetail problem(UUID moduleId) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"A training module with this code exists.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Module code taken");
		problem.setProperty("moduleId", moduleId.toString());
		return problem;
	}

}
