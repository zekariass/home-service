package com.homeservice.api.training;

import java.util.List;

/** A new module: its stable code, names, categories and whether it needs a practical sign-off. */
public record NewTrainingModule(String code, List<TrainingText> names, List<String> categoryCodes,
		boolean practicalSignOffRequired) {

	public NewTrainingModule {
		names = List.copyOf(names);
		categoryCodes = List.copyOf(categoryCodes);
	}

}
