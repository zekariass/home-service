package com.homeservice.api.promotions.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A malformed request header (400). */
@ResponseStatus(code = HttpStatus.BAD_REQUEST)
class PromotionsBadRequestException extends RuntimeException {

	PromotionsBadRequestException(String message) {
		super(message);
	}

}
