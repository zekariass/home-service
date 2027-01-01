package com.homeservice.api.training;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A module's content as staff edit it (the draft) or as it was published (a version): names,
 * categories, languages, lessons, and the quiz with its answer keys (training.yaml
 * TrainingModuleContent). Staff only: the provider app gets {@link MyTrainingModuleContentView},
 * which has no answer keys. Training content, never personal data.
 * @param categoryCodes the service categories the module is for; empty: every category
 * @param languages the market's languages the module is offered in; it counts for certification
 * only when its version has every language of the market, each reviewed (Q12)
 * @param passMarkPercent overrides the market's pass mark (Q2); fixed into a version when published
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrainingModuleContent(@NotNull List<@Valid @NotNull TrainingText> names,
		@Nullable List<@Valid @NotNull TrainingText> summaries,
		@NotNull List<@NotNull @Pattern(regexp = "^[a-z][a-z0-9]*(-[a-z0-9]+)*$") String> categoryCodes,
		@NotNull List<@NotNull @Pattern(regexp = "^[a-z]{2,3}$") String> languages,
		@NotNull Boolean practicalSignOffRequired, @Nullable @Min(1) @Max(100) Integer passMarkPercent,
		@NotNull @Size(max = 50) List<@Valid @NotNull TrainingLesson> lessons, @Nullable @Valid TrainingQuiz quiz) {

	public TrainingModuleContent {
		names = List.copyOf(names);
		summaries = (summaries == null) ? null : List.copyOf(summaries);
		categoryCodes = List.copyOf(categoryCodes);
		languages = List.copyOf(languages);
		lessons = List.copyOf(lessons);
	}

	/** The empty draft of a new module. */
	static TrainingModuleContent empty(List<TrainingText> names, List<String> categoryCodes,
			boolean practicalSignOffRequired) {
		return new TrainingModuleContent(names, null, categoryCodes, List.of(), practicalSignOffRequired, null,
				List.of(), null);
	}

	@Override
	public String toString() {
		return "TrainingModuleContent[lessons=" + this.lessons.size() + ", quiz=" + (this.quiz != null) + "]";
	}

}
