package com.homeservice.api.markets;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no active city with the requested ID. The API answers 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no active city with this ID.")
public class CityNotFoundException extends RuntimeException {

	public CityNotFoundException(UUID cityId) {
		super("No active city " + cityId + " in the current market");
	}

}
