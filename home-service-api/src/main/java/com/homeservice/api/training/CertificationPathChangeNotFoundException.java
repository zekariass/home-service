package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No certification path change with this ID in this market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No certification path change with this ID in this market.")
public class CertificationPathChangeNotFoundException extends RuntimeException {

	public CertificationPathChangeNotFoundException(UUID changeId) {
		super("No certification path change " + changeId);
	}

}
