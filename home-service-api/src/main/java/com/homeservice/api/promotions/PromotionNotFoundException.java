package com.homeservice.api.promotions;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no promotion with this ID (404). */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class PromotionNotFoundException extends RuntimeException {

	public PromotionNotFoundException(UUID promotionId) {
		super("No promotion " + promotionId + " in the current market");
	}

}
