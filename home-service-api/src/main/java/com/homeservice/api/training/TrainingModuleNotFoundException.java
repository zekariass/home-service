package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No training module with this ID in the current market, or none the caller may see (404). */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No training module with this ID in this market.")
public class TrainingModuleNotFoundException extends RuntimeException {

	public TrainingModuleNotFoundException(UUID moduleId) {
		super("No training module " + moduleId);
	}

}
