package com.homeservice.api.training.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * The market's quiz settings (training.yaml TrainingSettings), seeded by migration; every value
 * ILLUSTRATIVE until the owner decides (Q2, Q3, Q4). Read only: a change is a new migration.
 */
@Entity
@Table(name = "training_settings")
public class TrainingSettingsEntity extends MarketScopedEntity {

	@Column(name = "quiz_pass_mark_percent", nullable = false, updatable = false)
	private int quizPassMarkPercent;

	@Column(name = "quiz_retake_limit", updatable = false)
	private @Nullable Integer quizRetakeLimit;

	@Column(name = "quiz_retake_wait_hours", nullable = false, updatable = false)
	private int quizRetakeWaitHours;

	@Column(name = "quiz_attempt_expiry_hours", nullable = false, updatable = false)
	private int quizAttemptExpiryHours;

	@Column(name = "offline_attempts_count", nullable = false, updatable = false)
	private boolean offlineAttemptsCount;

	@Column(name = "online_submission_window_minutes", nullable = false, updatable = false)
	private int onlineSubmissionWindowMinutes;

	@Column(name = "illustrative", nullable = false, updatable = false)
	private boolean illustrative;

	protected TrainingSettingsEntity() {
	}

	public int getQuizPassMarkPercent() {
		return quizPassMarkPercent;
	}

	public @Nullable Integer getQuizRetakeLimit() {
		return quizRetakeLimit;
	}

	public int getQuizRetakeWaitHours() {
		return quizRetakeWaitHours;
	}

	public int getQuizAttemptExpiryHours() {
		return quizAttemptExpiryHours;
	}

	public boolean isOfflineAttemptsCount() {
		return offlineAttemptsCount;
	}

	public int getOnlineSubmissionWindowMinutes() {
		return onlineSubmissionWindowMinutes;
	}

	public boolean isIllustrative() {
		return illustrative;
	}

}
