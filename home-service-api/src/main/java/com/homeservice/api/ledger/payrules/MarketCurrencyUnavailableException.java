package com.homeservice.api.ledger.payrules;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The current market's currency cannot be confirmed, so no pay is evaluated in it: the markets
 * module publishes a market's currency only while the market is active, and a pay book is paid
 * only in its market's currency (open question 9). It fails closed: a market that is still being
 * prepared, or no longer active, pays nobody until it is active.
 */
@ResponseStatus(code = HttpStatus.UNPROCESSABLE_CONTENT, reason = "The market's currency is not available.")
public class MarketCurrencyUnavailableException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public MarketCurrencyUnavailableException(String message) {
		super(message);
	}

}
