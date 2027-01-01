package com.homeservice.api.support;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 400: a request the safeguarding operations cannot read, for example a cursor this API did not issue. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The request is not valid.")
public class SafeguardingBadRequestException extends RuntimeException {

	public SafeguardingBadRequestException(String message) {
		super(message);
	}

}
