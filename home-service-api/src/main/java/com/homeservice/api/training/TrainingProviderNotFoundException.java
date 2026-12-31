package com.homeservice.api.training;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The signed-in provider account has no open provider record (APPLICANT, ACTIVE or SUSPENDED):
 * every provider-app training operation answers 404 (training.yaml, "Two audiences").
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No open provider record is linked to the account.")
public class TrainingProviderNotFoundException extends RuntimeException {

	public TrainingProviderNotFoundException() {
		super("No open provider record is linked to the account");
	}

}
