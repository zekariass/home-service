package com.homeservice.api.communications;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * 404: the record does not exist in the market, or the caller may not see it by its owning module's
 * rule (communications.yaml RECORDS), so its existence is not revealed.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such record.")
public class RecordNotFoundException extends RuntimeException {

	public RecordNotFoundException() {
		super("No such record for the caller in the current market");
	}

}
