package com.homeservice.api.fulfilment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 404: no visit alert with this ID in the current market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such visit alert.")
public class VisitAlertNotFoundException extends RuntimeException {

	public VisitAlertNotFoundException(UUID alertId) {
		super("No visit alert " + alertId + " in the current market");
	}

}
