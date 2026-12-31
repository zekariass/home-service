package com.homeservice.api.training;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * An option as staff edit it, with its ANSWER KEY ({@code correct}): staff only, never sent to the
 * provider app (training.yaml QuizOption).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QuizOption(@NotNull @Pattern(regexp = "^[a-z][a-z0-9-]{0,39}$") String id,
		@NotNull List<@Valid @NotNull TrainingText> texts, @Nullable List<@Valid @NotNull MediaRef> media,
		@NotNull Boolean correct) {

	public QuizOption {
		texts = List.copyOf(texts);
		media = (media == null) ? null : List.copyOf(media);
	}

	@Override
	public String toString() {
		return "QuizOption[id=" + this.id + "]";
	}

}
