package com.homeservice.api.support;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 404: no such provider, meet-and-greet or record in the current market. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class SafeguardingNotFoundException extends RuntimeException {

	public SafeguardingNotFoundException() {
		super("Not found in the current market");
	}

}
