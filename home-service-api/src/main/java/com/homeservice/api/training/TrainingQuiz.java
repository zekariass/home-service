package com.homeservice.api.training;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** A module's quiz as staff edit it: a fixed list of questions graded by the server (training.yaml TrainingQuiz). */
public record TrainingQuiz(@NotNull @Size(min = 1, max = 100) List<@Valid @NotNull QuizQuestion> questions) {

	public TrainingQuiz {
		questions = List.copyOf(questions);
	}

	@Override
	public String toString() {
		return "TrainingQuiz[questions=" + this.questions.size() + "]";
	}

}
