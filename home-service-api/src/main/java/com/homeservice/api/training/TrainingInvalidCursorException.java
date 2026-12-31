package com.homeservice.api.training;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A {@code cursor} that is not a {@code nextCursor} this API issued (400). */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The cursor is not valid.")
public class TrainingInvalidCursorException extends RuntimeException {

	public TrainingInvalidCursorException() {
		super("Invalid cursor");
	}

}
