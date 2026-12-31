package com.homeservice.api.training;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * A lesson as staff edit it, with its texts and media in every language (training.yaml
 * TrainingLesson). {@code bodies} may be empty: a lesson can be media only.
 */
public record TrainingLesson(@NotNull @Pattern(regexp = "^[a-z][a-z0-9-]{0,39}$") String id,
		@NotNull List<@Valid @NotNull TrainingText> titles, @NotNull List<@Valid @NotNull TrainingText> bodies,
		@NotNull List<@Valid @NotNull MediaRef> media) {

	public TrainingLesson {
		titles = List.copyOf(titles);
		bodies = List.copyOf(bodies);
		media = List.copyOf(media);
	}

}
