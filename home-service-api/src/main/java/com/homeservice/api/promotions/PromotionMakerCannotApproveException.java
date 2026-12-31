package com.homeservice.api.promotions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The checker created, edited or submitted the promotion (403, promotions.yaml MAKER-CHECKER):
 * whatever permissions they hold, a maker never decides their own promotion.
 */
@ResponseStatus(HttpStatus.FORBIDDEN)
public class PromotionMakerCannotApproveException extends RuntimeException {

	public PromotionMakerCannotApproveException() {
		super("A maker of the promotion cannot decide it");
	}

}
