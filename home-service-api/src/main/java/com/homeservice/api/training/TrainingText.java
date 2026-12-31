package com.homeservice.api.training;

import jakarta.validation.constraints.NotNull;

/**
 * A text in one language (training.yaml TrainingText, also the shape of markets' LocalizedName):
 * training content, never personal data. Not annotated with Bean Validation: names follow markets'
 * LocalizedName, which has no limits, and the other texts' limits (1 to 4000 characters) are checked
 * with the draft ({@link DraftChecks}); the language must be one of the market's (422).
 * @param language one of the market's languages
 * @param text the text
 */
public record TrainingText(@NotNull String language, @NotNull String text) {

	/** The length the contract allows for every training text but a name (training.yaml TrainingText). */
	static final int MAX_LENGTH = 4000;

}
