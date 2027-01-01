package com.homeservice.api.training;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.training.persistence.CertificationAwardEntity;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.PracticalSignOffEntity;
import com.homeservice.api.training.persistence.PracticalSignOffRepository;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;

/**
 * Records and withdraws module completions (training.yaml "COMPLETIONS, CERTIFICATION PATHS AND
 * AWARDS"): a COMPLETED completion as soon as the provider has what the module's current version
 * needs, a SUBMITTED, PASSED, counted, not VOIDED attempt when it has a quiz, and a RECORDED,
 * COMPETENT practical sign-off when it needs one (the earliest of each); a completion is WITHDRAWN
 * when the attempt or sign-off it rests on is voided. The caller holds the provider's lock, so two
 * evaluations of one provider never both record a completion.
 */
@Component
class TrainingCompletionRecorder {

	/** The record type of completions in the status history. */
	static final String RECORD_TYPE = TrainingCompletionLifecycle.RECORD_TYPE;

	static final String CREATED_EVENT = TrainingCompletionLifecycle.COMPLETED_EVENT;

	private final TrainingCompletionRepository completions;

	private final QuizAttemptRepository attempts;

	private final PracticalSignOffRepository signOffs;

	private final CertificationAwardRepository storedAwards;

	private final TrainingRecords records;

	private final CertificationAwards awards;

	TrainingCompletionRecorder(TrainingCompletionRepository completions, QuizAttemptRepository attempts,
			PracticalSignOffRepository signOffs, CertificationAwardRepository storedAwards, TrainingRecords records,
			CertificationAwards awards) {
		this.completions = completions;
		this.attempts = attempts;
		this.signOffs = signOffs;
		this.storedAwards = storedAwards;
		this.records = records;
		this.awards = awards;
	}

	/**
	 * Records the provider's completion of the module if it is now due, and publishes
	 * {@link TrainingModuleCompleted} after commit; then awards every certification level the
	 * provider's completions now meet, in the same transaction ({@link CertificationAwards}).
	 * A COMPLETED completion that is due for a refresher (Q6, {@link #refresherDue}) is replaced
	 * when evidence newer than the expiry exists: it is WITHDRAWN, and the new completion rests on
	 * the latest evidence instead of the earliest. Older evidence changes nothing, so it stays due.
	 * @param current the module's current content, which says what a completion needs
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Optional<TrainingCompletionEntity> evaluate(UUID providerId, UUID moduleId, TrainingModuleContent current) {
		Optional<TrainingCompletionEntity> existing = this.completions.findByProviderIdAndModuleIdAndStatus(providerId,
				moduleId, TrainingCompletionStatus.COMPLETED);
		Optional<Instant> expiredAt = existing.isPresent() ? refresherDueSince(existing.get(),
				this.storedAwards.findByProviderIdOrderByAwardedAtDescIdDesc(providerId)) : Optional.empty();
		boolean refresh = expiredAt.isPresent();
		if (existing.isPresent() && !refresh) {
			return Optional.empty();
		}
		// The earliest pass for a first completion; the latest for a refresher.
		Comparator<Instant> pick = refresh ? Comparator.reverseOrder() : Comparator.naturalOrder();
		UUID attemptId = null;
		Instant evidenceAt = Instant.MIN;
		if (current.quiz() != null) {
			Optional<QuizAttemptEntity> pass = this.attempts
				.findByProviderIdAndModuleIdOrderByIssuedAtDesc(providerId, moduleId)
				.stream()
				.filter(QuizAttemptEntity::isCountedPass)
				.min(Comparator.comparing(attempt -> Objects.requireNonNull(attempt.getReceivedAt()), pick));
			if (pass.isEmpty()) {
				return Optional.empty();
			}
			attemptId = pass.get().id();
			evidenceAt = Objects.requireNonNull(pass.get().getReceivedAt());
		}
		UUID signOffId = null;
		if (current.practicalSignOffRequired()) {
			// Newest first.
			List<PracticalSignOffEntity> recorded = this.signOffs.findByProviderIdOrderByRecordedAtDescIdDesc(providerId)
				.stream()
				.filter(signOff -> signOff.getModuleId().equals(moduleId)
						&& signOff.getStatus() == PracticalSignOffStatus.RECORDED)
				.toList();
			// OPEN-QUESTION (Q6; https://github.com/zekariass/home-service/pull/94): whether a refresher of a
			// module with a quiz and a sign-off needs a new sign-off is not settled; a new pass alone is one,
			// and the sign-off may be old. Fail-closed placeholder: for a refresher the provider's latest
			// sign-off of the module must be COMPETENT, so a NOT_YET_COMPETENT one at the refresher holds it.
			Optional<PracticalSignOffEntity> competent = refresh
					? recorded.stream().findFirst().filter(PracticalSignOffEntity::isRecordedCompetent)
					: recorded.stream()
						.filter(PracticalSignOffEntity::isRecordedCompetent)
						.min(Comparator.comparing(PracticalSignOffEntity::getRecordedAt));
			if (competent.isEmpty()) {
				return Optional.empty();
			}
			signOffId = competent.get().id();
			evidenceAt = latest(evidenceAt, competent.get().getRecordedAt());
		}
		if (attemptId == null && signOffId == null) {
			return Optional.empty();
		}
		if (refresh) {
			// Only evidence newer than the expiry is a refresher. Older evidence (say a second sign-off
			// recorded before the expiry) would replace the completion with one that earns nothing and
			// is no longer due for a refresher, which would strand the level; so it changes nothing.
			if (!evidenceAt.isAfter(latest(existing.get().getCompletedAt(), expiredAt.get()))) {
				return Optional.empty();
			}
			withdrawOnly(existing.get());
		}
		// Completed when its evidence was, not when this row is written: a completion recreated after a
		// withdrawal rests on older evidence, and CertificationAwards compares this time with the end of
		// a revoked or expired award, so older evidence must not earn that level again.
		TrainingCompletionEntity completion = this.completions.saveAndFlush(
				new TrainingCompletionEntity(providerId, moduleId, attemptId, signOffId, evidenceAt));
		this.records.recordCreated(RECORD_TYPE, completion.id(), TrainingCompletionStatus.COMPLETED, CREATED_EVENT,
				TrainingRecords.system());
		this.records.publish(new TrainingModuleCompleted(UuidV7.next(), MarketScope.require(), providerId, moduleId,
				completion.id()));
		this.awards.evaluate(providerId);
		return Optional.of(completion);
	}

	private static Instant latest(Instant first, Instant second) {
		return first.isAfter(second) ? first : second;
	}

	/**
	 * Whether the completion is due for a refresher (Q6, training.yaml "CERTIFICATION EXPIRY AND
	 * REFRESHERS"): an EXPIRED award rests on it, and no ACTIVE or REVOKED award does, so newer
	 * evidence may replace it (the expired level comes back once every module it rests on is
	 * refreshed, CertificationAwards), and a revoked level stays ended.
	 * @param providerAwards the provider's awards
	 */
	static boolean refresherDue(TrainingCompletionEntity completion, List<CertificationAwardEntity> providerAwards) {
		return refresherDueSince(completion, providerAwards).isPresent();
	}

	/**
	 * When the completion became due for a refresher ({@link #refresherDue}): the latest end of the
	 * EXPIRED awards that rest on it; empty when it is not due.
	 * <p>
	 * A module on the paths of two skills is not due while the other skill's award resting on the
	 * same completion is still ACTIVE (fail-closed; the PR lists it as an open question).
	 */
	static Optional<Instant> refresherDueSince(TrainingCompletionEntity completion,
			List<CertificationAwardEntity> providerAwards) {
		Optional<Instant> expiredAt = Optional.empty();
		for (CertificationAwardEntity award : providerAwards) {
			if (!CertificationAwards.completionIds(award).contains(completion.id())) {
				continue;
			}
			if (award.getStatus() != CertificationAwardStatus.EXPIRED) {
				return Optional.empty();
			}
			Instant endedAt = Objects.requireNonNull(award.getEndedAt(), "endedAt");
			expiredAt = Optional.of(expiredAt.isEmpty() ? endedAt : latest(expiredAt.get(), endedAt));
		}
		return expiredAt;
	}

	/** The modules of the COMPLETED completions that are due for a refresher ({@link #refresherDue}). */
	static Set<UUID> refresherDueModules(List<TrainingCompletionEntity> completed,
			List<CertificationAwardEntity> providerAwards) {
		return completed.stream()
			.filter(completion -> completion.getStatus() == TrainingCompletionStatus.COMPLETED
					&& refresherDue(completion, providerAwards))
			.map(TrainingCompletionEntity::getModuleId)
			.collect(Collectors.toSet());
	}

	/** Whether an ACTIVE certification award rests on the completion (the void guard). */
	@Transactional(propagation = Propagation.MANDATORY)
	boolean activeAwardRestsOn(Optional<TrainingCompletionEntity> completion) {
		return completion.isPresent() && this.storedAwards
			.findByProviderIdOrderByAwardedAtDescIdDesc(completion.get().getProviderId())
			.stream()
			.anyMatch(award -> award.getStatus() == CertificationAwardStatus.ACTIVE
					&& CertificationAwards.completionIds(award).contains(completion.get().id()));
	}

	/**
	 * Withdraws the completion, publishes {@link TrainingCompletionWithdrawn} after commit, and
	 * records a new completion of the module if what remains still makes one (for example another
	 * COMPETENT sign-off). The voiding that calls this has checked that no ACTIVE award rests on it.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void withdraw(TrainingCompletionEntity completion, TrainingModuleContent current) {
		withdrawOnly(completion);
		evaluate(completion.getProviderId(), completion.getModuleId(), current);
	}

	/** Withdraws the completion and publishes {@link TrainingCompletionWithdrawn} after commit. */
	private void withdrawOnly(TrainingCompletionEntity completion) {
		TransitionResult<TrainingCompletionStatus, TrainingCompletionLifecycle.Event> result = TrainingRecords.apply(
				TrainingCompletionLifecycle.TABLE, completion.getStatus(), TrainingCompletionLifecycle.Event.WITHDRAW,
				TrainingRecords.system(), TrainingCompletionLifecycle.Context.NONE);
		completion.withdrawn(this.records.now());
		completion.changeStatus(result.to());
		this.completions.flush();
		this.records.recordTransition(RECORD_TYPE, completion.id(), result, TrainingRecords.system());
		this.records.publish(new TrainingCompletionWithdrawn(UuidV7.next(), MarketScope.require(),
				completion.getProviderId(), completion.getModuleId(), completion.id()));
	}

}
