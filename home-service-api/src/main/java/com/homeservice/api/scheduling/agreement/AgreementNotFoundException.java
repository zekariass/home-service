package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no agreement with the requested ID. The API answers 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no agreement with this ID.")
public class AgreementNotFoundException extends RuntimeException {

	public AgreementNotFoundException(UUID agreementId) {
		super("No agreement " + agreementId + " in the current market");
	}

}
