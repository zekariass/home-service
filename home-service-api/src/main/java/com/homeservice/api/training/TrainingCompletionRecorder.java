package com.homeservice.api.training;

import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
import com.homeservice.api.training.persistence.TrainingCompletionEntity;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;

/**
 * Records module completions (training.yaml "COMPLETIONS, CERTIFICATION PATHS AND AWARDS"): a
 * COMPLETED completion as soon as the provider has what the module's current version needs, a
 * SUBMITTED, PASSED, counted, not VOIDED attempt when it has a quiz, and a RECORDED, COMPETENT
 * practical sign-off when it needs one. Practical sign-offs arrive with P1.T1b-2: until then a module
 * that needs one is never completed here. The caller holds the provider's lock, so two
 * evaluations of one provider never both record a completion.
 */
@Component
class TrainingCompletionRecorder {

	/** The record type of completions in the status history. */
	static final String RECORD_TYPE = "training.completion";

	static final String CREATED_EVENT = "COMPLETE";

	private final TrainingCompletionRepository completions;

	private final QuizAttemptRepository attempts;

	private final TrainingRecords records;

	private final CertificationAwards awards;

	TrainingCompletionRecorder(TrainingCompletionRepository completions, QuizAttemptRepository attempts,
			TrainingRecords records, CertificationAwards awards) {
		this.completions = completions;
		this.attempts = attempts;
		this.records = records;
		this.awards = awards;
	}

	/**
	 * Records the provider's completion of the module if it is now due, and publishes
	 * {@link TrainingModuleCompleted} after commit; then awards every certification level the
	 * provider's completions now meet, in the same transaction ({@link CertificationAwards}).
	 * @param current the module's current content, which says what a completion needs
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Optional<TrainingCompletionEntity> evaluate(UUID providerId, UUID moduleId, TrainingModuleContent current) {
		if (this.completions.findByProviderIdAndModuleIdAndStatus(providerId, moduleId,
				TrainingCompletionStatus.COMPLETED).isPresent()) {
			return Optional.empty();
		}
		if (current.practicalSignOffRequired()) {
			// OPEN until P1.T1b-2 records practical sign-offs.
			return Optional.empty();
		}
		Optional<QuizAttemptEntity> pass = this.attempts.findByProviderIdAndModuleIdOrderByIssuedAtDesc(providerId, moduleId)
			.stream()
			.filter(QuizAttemptEntity::isCountedPass)
			.min(Comparator.comparing(attempt -> Objects.requireNonNull(attempt.getReceivedAt())));
		if (current.quiz() == null || pass.isEmpty()) {
			return Optional.empty();
		}
		TrainingCompletionEntity completion = this.completions.saveAndFlush(
				new TrainingCompletionEntity(providerId, moduleId, pass.get().id(), this.records.now()));
		this.records.recordCreated(RECORD_TYPE, completion.id(), TrainingCompletionStatus.COMPLETED, CREATED_EVENT,
				TrainingRecords.system());
		this.records.publish(new TrainingModuleCompleted(UuidV7.next(), MarketScope.require(), providerId, moduleId,
				completion.id()));
		this.awards.evaluate(providerId);
		return Optional.of(completion);
	}

}
