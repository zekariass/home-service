package com.homeservice.api.training;

import java.util.List;
import java.util.UUID;

/**
 * A module in the provider app's academy list (training.yaml MyTrainingModuleSummary): its current
 * version, languages and download size per language (for a Wi-Fi prompt), and the provider's
 * progress. {@code relevantSkillCodes} are the skills of the provider's categories whose
 * certification path requires the module (Q11); certification paths arrive with P1.T1b, so until
 * then the list is empty.
 */
public record MyTrainingModuleSummaryView(UUID moduleId, String code, List<TrainingText> names,
		List<String> categoryCodes, int currentVersion, List<String> languages, boolean practicalSignOffRequired,
		boolean hasQuiz, int lessonCount, List<DownloadSize> downloadSizes, List<String> relevantSkillCodes,
		MyTrainingProgressView progress) {

	/** The total size of the version's media files in one language. */
	public record DownloadSize(String language, long sizeBytes) {
	}

}
