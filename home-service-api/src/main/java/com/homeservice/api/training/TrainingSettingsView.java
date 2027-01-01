package com.homeservice.api.training;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The market's quiz settings (training.yaml TrainingSettings), seeded by migration per market; every
 * value is ILLUSTRATIVE, and {@code illustrative} says so: Q3's follow the owner's decision (3
 * retakes, then a 24-hour wait), Q2's and Q4's are placeholders.
 * @param quizRetakeLimit retakes after the first attempt before the wait, counted in FAILED attempts
 * since the latest pass; null: no limit
 * @param quizRetakeWaitHours the wait after a round of attempts that all FAILED; 0: no wait
 * @param certificationGraceDays Q14, decided: the days a provider holding a level has to complete
 * the modules a path change adds to it (90 seeded, the register's accepted value); null: not
 * configured
 * @param certificationLanguages Q12, decided: the languages every module must be in, each with a
 * native speaker's review recorded, to count for certification (Amharic and English in Ethiopia,
 * the register's accepted value); null: not configured, and no module counts
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrainingSettingsView(int quizPassMarkPercent, @Nullable Integer quizRetakeLimit, int quizRetakeWaitHours,
		int quizAttemptExpiryHours, boolean offlineAttemptsCount, int onlineSubmissionWindowMinutes,
		@Nullable Integer certificationGraceDays, @Nullable List<String> certificationLanguages, boolean illustrative) {
}
