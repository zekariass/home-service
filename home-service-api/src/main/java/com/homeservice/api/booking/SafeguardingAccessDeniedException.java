package com.homeservice.api.booking;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A staff change names or would affect a safeguarding ({@code child_or_elderly}) answer, and the
 * caller lacks {@code booking.view-safeguarding-details} (contract FormAnswersChange, Q18). Every
 * such refusal has the same generic 403 body, so it never tells whether an answer exists.
 */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "The signed-in user is not allowed to do this.")
public class SafeguardingAccessDeniedException extends RuntimeException {

	public SafeguardingAccessDeniedException() {
		super("Safeguarding answers are not accessible");
	}

}
