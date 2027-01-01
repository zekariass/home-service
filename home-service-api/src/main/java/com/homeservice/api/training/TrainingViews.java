package com.homeservice.api.training;

import java.util.List;
import java.util.Objects;

import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleVersionEntity;
import com.homeservice.api.training.persistence.TrainingSettingsEntity;

/** Entity-to-view mapping of the staff library, by hand. */
final class TrainingViews {

	private TrainingViews() {
	}

	static TrainingModuleView module(TrainingModuleEntity module, List<TrainingModuleVersionEntity> versionsNewestFirst,
			List<CertificationLevelRef> requiredBy) {
		return new TrainingModuleView(module.id(), module.getCode(), module.getStatus(), module.getVersion(),
				ContentCodec.read(module.getDraftContent()), module.isDraftChanged(), module.getCurrentVersion(),
				versionsNewestFirst.stream()
					.map(version -> new TrainingModuleView.VersionSummary(version.getVersionNumber(),
							version.getPublishedAt(), TrainingActorView.staff(version.getPublishedByStaffId()),
							version.reviewedLanguages(), version.getNote()))
					.toList(),
				// Content files arrive with P0.16's training file purpose (P1.T1c).
				List.of(),
				requiredBy, module.getRetiredAt(),
				(module.getRetiredByStaffId() == null) ? null : TrainingActorView.staff(module.getRetiredByStaffId()),
				module.getRetirementReason(), Objects.requireNonNull(module.getCreatedAt()),
				Objects.requireNonNull(module.getUpdatedAt()));
	}

	/**
	 * A module in the library: names, categories and languages of the current version, or of the
	 * draft before the first publication.
	 */
	static TrainingModuleSummaryView summary(TrainingModuleEntity module, TrainingModuleContent listed) {
		return new TrainingModuleSummaryView(module.id(), module.getCode(), module.getStatus(), listed.names(),
				listed.categoryCodes(), listed.languages(), listed.practicalSignOffRequired(), listed.quiz() != null,
				module.getCurrentVersion(), module.getPublishedAt(), module.isDraftChanged(),
				Objects.requireNonNull(module.getUpdatedAt()));
	}

	static TrainingModuleVersionView version(TrainingModuleEntity module, TrainingModuleVersionEntity version) {
		return new TrainingModuleVersionView(module.id(), module.getCode(), version.getVersionNumber(),
				version.getPublishedAt(), TrainingActorView.staff(version.getPublishedByStaffId()),
				version.reviewedLanguages(), version.getPassMarkPercent(), ContentCodec.read(version.getContent()));
	}

	static TrainingSettingsView settings(TrainingSettingsEntity settings) {
		return new TrainingSettingsView(settings.getQuizPassMarkPercent(), settings.getQuizRetakeLimit(),
				settings.getQuizRetakeWaitHours(), settings.getQuizAttemptExpiryHours(),
				settings.isOfflineAttemptsCount(), settings.getOnlineSubmissionWindowMinutes(),
				settings.getCertificationGraceDays(), settings.getCertificationLanguages(), settings.isIllustrative());
	}

}
