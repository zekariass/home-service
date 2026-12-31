package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No certification award with this ID in this market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No certification award with this ID in this market.")
public class CertificationAwardNotFoundException extends RuntimeException {

	public CertificationAwardNotFoundException(UUID awardId) {
		super("No certification award " + awardId);
	}

}
