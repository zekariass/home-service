package com.homeservice.api.training;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The skill is not one of the market's (provider module's skill definitions). */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No skill with this code in this market.")
public class TrainingSkillNotFoundException extends RuntimeException {

	public TrainingSkillNotFoundException(String skillCode) {
		super("No skill " + skillCode);
	}

}
