package com.homeservice.api.training.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.training.TrainingSettingsService;
import com.homeservice.api.training.web.TrainingResponses.TrainingSettingsResponse;

/** The market's quiz settings in Admin (training.yaml {@code getAdminTrainingSettings}). */
@RestController
class AdminTrainingSettingsController {

	private final TrainingSettingsService settings;

	private final TrainingCallers callers;

	AdminTrainingSettingsController(TrainingSettingsService settings, TrainingCallers callers) {
		this.settings = settings;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/training/settings")
	TrainingSettingsResponse getAdminTrainingSettings() {
		this.callers.staff(TrainingCallers.VIEW_RECORDS);
		return TrainingSettingsResponse.from(this.settings.current());
	}

}
