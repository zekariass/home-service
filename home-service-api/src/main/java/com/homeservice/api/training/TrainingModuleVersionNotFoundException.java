package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The module has no published version with this number (404). */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The module has no published version with this number.")
public class TrainingModuleVersionNotFoundException extends RuntimeException {

	public TrainingModuleVersionNotFoundException(UUID moduleId, int version) {
		super("No version " + version + " of training module " + moduleId);
	}

}
