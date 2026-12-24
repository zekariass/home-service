package com.homeservice.api.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The staff user does not hold the permission in the current market. Answered with 403. */
@ResponseStatus(code = HttpStatus.FORBIDDEN,
		reason = "The signed-in user does not have the permission for this action in this market.")
public class MarketPermissionDeniedException extends RuntimeException {

	public MarketPermissionDeniedException(Permission permission) {
		super("Missing permission " + permission + " in the current market");
	}

}
