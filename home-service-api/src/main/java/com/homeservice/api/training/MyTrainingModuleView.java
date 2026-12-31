package com.homeservice.api.training;

import java.util.List;

/** A module in one language, the languages it is offered in, and the provider's progress (training.yaml MyTrainingModule). */
public record MyTrainingModuleView(MyTrainingModuleContentView content, List<String> languages,
		MyTrainingProgressView progress) {
}
