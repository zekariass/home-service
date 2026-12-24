package com.homeservice.api.provider;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A {@code cursor} that is not a {@code nextCursor} this API issued. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The cursor is not valid.")
public class InvalidCursorException extends RuntimeException {

	public InvalidCursorException() {
		super("Invalid cursor");
	}

}
