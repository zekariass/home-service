package com.homeservice.api.promotions;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The market has no such service credit grant (404). */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class ServiceCreditGrantNotFoundException extends RuntimeException {

	public ServiceCreditGrantNotFoundException(UUID grantId) {
		super("No service credit grant " + grantId);
	}

}
