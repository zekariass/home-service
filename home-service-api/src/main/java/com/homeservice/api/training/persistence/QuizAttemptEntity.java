package com.homeservice.api.training.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;
import com.homeservice.api.training.QuizAttemptStatus;
import com.homeservice.api.training.QuizOutcome;

/**
 * A quiz attempt issued to a provider, bound to one version, and once submitted its server grade.
 * Holds personal data about a worker (the answers chosen, the device's claims): never logged.
 * Change the status only through the attempt's transition table.
 */
@Entity
@Table(name = "training_quiz_attempts")
public class QuizAttemptEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "module_id", nullable = false, updatable = false)
	private UUID moduleId;

	@Column(name = "module_version", nullable = false, updatable = false)
	private int moduleVersion;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private QuizAttemptStatus status;

	@Column(name = "issued_at", nullable = false, updatable = false)
	private Instant issuedAt;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "question_count", nullable = false, updatable = false)
	private int questionCount;

	@Column(name = "pass_mark_percent", nullable = false, updatable = false)
	private int passMarkPercent;

	@Column(name = "received_at")
	private @Nullable Instant receivedAt;

	@Column(name = "language")
	private @Nullable String language;

	@Enumerated(EnumType.STRING)
	@Column(name = "outcome")
	private @Nullable QuizOutcome outcome;

	@Column(name = "correct_count")
	private @Nullable Integer correctCount;

	@Column(name = "counts_toward_completion")
	private @Nullable Boolean countsTowardCompletion;

	@Column(name = "answers")
	private @Nullable String answers;

	@Column(name = "fingerprint")
	private byte @Nullable [] fingerprint;

	@Column(name = "fingerprint_key_id")
	private @Nullable String fingerprintKeyId;

	@Column(name = "claimed_started_at")
	private @Nullable Instant claimedStartedAt;

	@Column(name = "claimed_completed_at")
	private @Nullable Instant claimedCompletedAt;

	@Column(name = "voided_at")
	private @Nullable Instant voidedAt;

	@Column(name = "voided_by_staff_id")
	private @Nullable UUID voidedByStaffId;

	@Column(name = "void_reason")
	private @Nullable String voidReason;

	@Column(name = "claimed_taken_offline")
	private @Nullable Boolean claimedTakenOffline;

	protected QuizAttemptEntity() {
		this.providerId = new UUID(0, 0);
		this.moduleId = new UUID(0, 0);
		this.status = QuizAttemptStatus.ISSUED;
		this.issuedAt = Instant.EPOCH;
		this.expiresAt = Instant.EPOCH;
	}

	public QuizAttemptEntity(UUID providerId, UUID moduleId, int moduleVersion, Instant issuedAt, Instant expiresAt,
			int questionCount, int passMarkPercent) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.moduleId = Objects.requireNonNull(moduleId, "moduleId");
		this.moduleVersion = moduleVersion;
		this.status = QuizAttemptStatus.ISSUED;
		this.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt");
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
		this.questionCount = questionCount;
		this.passMarkPercent = passMarkPercent;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/**
	 * Records the submission and the server's grade. The status changes separately, through the
	 * transition table.
	 */
	public void submitted(Submission submission) {
		this.receivedAt = submission.receivedAt();
		this.language = submission.language();
		this.outcome = submission.outcome();
		this.correctCount = submission.correctCount();
		this.countsTowardCompletion = submission.countsTowardCompletion();
		this.answers = submission.answers();
		this.fingerprint = submission.fingerprint().clone();
		this.fingerprintKeyId = submission.fingerprintKeyId();
		this.claimedStartedAt = submission.claimedStartedAt();
		this.claimedCompletedAt = submission.claimedCompletedAt();
		this.claimedTakenOffline = submission.claimedTakenOffline();
	}

	/**
	 * Records who voided the attempt, when and why. The status changes separately, through the
	 * transition table.
	 */
	public void voided(Instant at, UUID staffId, String reason) {
		this.voidedAt = Objects.requireNonNull(at, "at");
		this.voidedByStaffId = Objects.requireNonNull(staffId, "staffId");
		this.voidReason = Objects.requireNonNull(reason, "reason");
	}

	public @Nullable Instant getVoidedAt() {
		return voidedAt;
	}

	public @Nullable UUID getVoidedByStaffId() {
		return voidedByStaffId;
	}

	public @Nullable String getVoidReason() {
		return voidReason;
	}

	/** Stores a status the attempt's transition table returned. */
	public void changeStatus(QuizAttemptStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public UUID getModuleId() {
		return moduleId;
	}

	public int getModuleVersion() {
		return moduleVersion;
	}

	public QuizAttemptStatus getStatus() {
		return status;
	}

	public Instant getIssuedAt() {
		return issuedAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public int getQuestionCount() {
		return questionCount;
	}

	public int getPassMarkPercent() {
		return passMarkPercent;
	}

	public @Nullable Instant getReceivedAt() {
		return receivedAt;
	}

	public @Nullable String getLanguage() {
		return language;
	}

	public @Nullable QuizOutcome getOutcome() {
		return outcome;
	}

	public @Nullable Integer getCorrectCount() {
		return correctCount;
	}

	public @Nullable Boolean getCountsTowardCompletion() {
		return countsTowardCompletion;
	}

	public @Nullable String getAnswers() {
		return answers;
	}

	public byte @Nullable [] getFingerprint() {
		return (fingerprint == null) ? null : fingerprint.clone();
	}

	public @Nullable String getFingerprintKeyId() {
		return fingerprintKeyId;
	}

	public @Nullable Instant getClaimedStartedAt() {
		return claimedStartedAt;
	}

	public @Nullable Instant getClaimedCompletedAt() {
		return claimedCompletedAt;
	}

	public @Nullable Boolean getClaimedTakenOffline() {
		return claimedTakenOffline;
	}

	/** Whether this is a submitted, counted PASSED result that is not voided. */
	public boolean isCountedPass() {
		return this.status == QuizAttemptStatus.SUBMITTED && this.outcome == QuizOutcome.PASSED
				&& Boolean.TRUE.equals(this.countsTowardCompletion);
	}

	@Override
	public String toString() {
		return "QuizAttemptEntity[id=" + getId() + ", status=" + this.status + "]";
	}

	/**
	 * A graded submission.
	 * @param answers the chosen options, JSON, staff only
	 * @param fingerprint HMAC of the language and the answers as sets (training.yaml "QUIZZES")
	 */
	public record Submission(Instant receivedAt, String language, QuizOutcome outcome, int correctCount,
			boolean countsTowardCompletion, String answers, byte[] fingerprint, String fingerprintKeyId,
			@Nullable Instant claimedStartedAt, @Nullable Instant claimedCompletedAt,
			@Nullable Boolean claimedTakenOffline) {

		@Override
		public String toString() {
			return "Submission[outcome=" + this.outcome + "]";
		}

	}

}
