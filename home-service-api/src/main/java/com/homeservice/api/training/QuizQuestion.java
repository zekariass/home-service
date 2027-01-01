package com.homeservice.api.training;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A quiz question as staff edit it, with its options and their answer keys (training.yaml QuizQuestion).
 * @param lessonId the lesson the question is about, which a provider who answers it wrongly is told
 * to review (Q9); null: none
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record QuizQuestion(@NotNull @Pattern(regexp = "^[a-z][a-z0-9-]{0,39}$") String id,
		@NotNull QuizQuestionType type, @NotNull List<@Valid @NotNull TrainingText> prompts,
		@Nullable List<@Valid @NotNull MediaRef> media,
		@NotNull @Size(min = 2, max = 8) List<@Valid @NotNull QuizOption> options,
		@Nullable @Pattern(regexp = "^[a-z][a-z0-9-]{0,39}$") String lessonId) {

	public QuizQuestion {
		prompts = List.copyOf(prompts);
		media = (media == null) ? null : List.copyOf(media);
		options = List.copyOf(options);
	}

	@Override
	public String toString() {
		return "QuizQuestion[id=" + this.id + "]";
	}

}
