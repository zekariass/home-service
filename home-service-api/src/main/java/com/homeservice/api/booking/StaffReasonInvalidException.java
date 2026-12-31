package com.homeservice.api.booking;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A staff reason that cannot be stored: it is blank (Unicode-aware, see {@code StaffNotes}) or holds
 * a NUL character (U+0000), which PostgreSQL cannot store in text, so it would otherwise fail with a
 * server error. Answered with 400, for an
 * operation whose contract has no 422 ({@code withdrawRequestOnBehalf}).
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The reason holds a character that is not allowed.")
public class StaffReasonInvalidException extends RuntimeException {

	public StaffReasonInvalidException() {
		super("The reason is blank or holds a NUL character");
	}

}
