package com.homeservice.api.training;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The market's quiz settings (training.yaml TrainingSettings), seeded by migration; every value is
 * ILLUSTRATIVE until the owner decides (Q2, Q3, Q4), and {@code illustrative} says so.
 * @param quizRetakeLimit retakes allowed after the first submitted attempt; null: no limit
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrainingSettingsView(int quizPassMarkPercent, @Nullable Integer quizRetakeLimit, int quizRetakeWaitHours,
		int quizAttemptExpiryHours, boolean offlineAttemptsCount, int onlineSubmissionWindowMinutes,
		boolean illustrative) {
}
