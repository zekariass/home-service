package com.homeservice.api.training;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * How the training module stores a module's content and an attempt's answers: JSON, written by
 * its own mapper (absent values left out), so that the stored text does not change with the
 * application's mapper settings and a draft can be compared with the version it was copied from.
 */
final class ContentCodec {

	private static final JsonMapper MAPPER = JsonMapper.builder()
		.changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
		.build();

	private ContentCodec() {
	}

	static String write(TrainingModuleContent content) {
		return MAPPER.writeValueAsString(content);
	}

	static TrainingModuleContent read(String json) {
		return MAPPER.readValue(json, TrainingModuleContent.class);
	}

	static String writeAnswers(List<StoredAnswer> answers) {
		return MAPPER.writeValueAsString(answers);
	}

	static List<StoredAnswer> readAnswers(String json) {
		return MAPPER.readValue(json, new TypeReference<List<StoredAnswer>>() {
		});
	}

	/**
	 * An answer as kept on a submitted attempt, with whether the server graded it correct: staff
	 * only (training.yaml AdminQuizAnswer), never sent to the provider. {@code lessonId} is the
	 * question's lesson when graded (Q9), absent on attempts graded before questions named one.
	 */
	record StoredAnswer(String questionId, List<String> optionIds, boolean correct, @Nullable String lessonId) {

		StoredAnswer {
			optionIds = List.copyOf(optionIds);
		}

	}

}
