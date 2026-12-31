package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No quiz attempt with this ID that is the caller's (404, the same as one that does not exist). */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No quiz attempt with this ID.")
public class QuizAttemptNotFoundException extends RuntimeException {

	public QuizAttemptNotFoundException(UUID attemptId) {
		super("No quiz attempt " + attemptId);
	}

}
