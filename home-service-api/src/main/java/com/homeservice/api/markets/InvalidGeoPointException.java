package com.homeservice.api.markets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A latitude or longitude is out of range or not a number. The API answers 400. */
@ResponseStatus(code = HttpStatus.BAD_REQUEST,
		reason = "Coordinates must be a latitude from -90 to 90 and a longitude from -180 to 180.")
public class InvalidGeoPointException extends IllegalArgumentException {

	public InvalidGeoPointException() {
		super("Coordinates out of range");
	}

}
