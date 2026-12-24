package com.homeservice.api.communications.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** An update lists a channel twice. The API answers 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "Each channel may be listed once.")
class DuplicateChannelException extends RuntimeException {

	DuplicateChannelException() {
		super("A channel is listed twice");
	}

}
