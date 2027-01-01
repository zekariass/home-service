package com.homeservice.api.training;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.persistence.PracticalSignOffEntity;
import com.homeservice.api.training.persistence.PracticalSignOffRepository;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
import com.homeservice.api.training.persistence.TrainingCompletionRepository;
import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleRepository;
import com.homeservice.api.training.persistence.TrainingModuleVersionRepository;

/**
 * Every status change of a training module or a quiz attempt goes through here, in the caller's
 * transaction: the transition table decides (a rejection is answered as 409
 * {@code training-state-conflict}, with the rejection as its cause), the new status is stored, the
 * status history records it, and the row's side effects run.
 */
@Component
class TrainingTransitions {

	private final TrainingRecords records;

	private final QuizAttemptRepository attempts;

	private final TrainingModuleRepository modules;

	private final TrainingModuleVersionRepository versions;

	private final TrainingCompletionRecorder completions;

	private final Timers timers;

	private final PracticalSignOffRepository signOffs;

	private final TrainingCompletionRepository storedCompletions;

	TrainingTransitions(TrainingRecords records, QuizAttemptRepository attempts, TrainingModuleRepository modules,
			TrainingModuleVersionRepository versions, TrainingCompletionRecorder completions, Timers timers,
			PracticalSignOffRepository signOffs, TrainingCompletionRepository storedCompletions) {
		this.records = records;
		this.attempts = attempts;
		this.modules = modules;
		this.versions = versions;
		this.completions = completions;
		this.timers = timers;
		this.signOffs = signOffs;
		this.storedCompletions = storedCompletions;
	}

	/** Applies a module event. Publication's and retirement's own facts are the caller's to store. */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<TrainingModuleStatus, TrainingModuleLifecycle.Event> changeModule(TrainingModuleEntity module,
			TrainingModuleLifecycle.Event event, Actor actor, TrainingModuleLifecycle.Context context) {
		TransitionResult<TrainingModuleStatus, TrainingModuleLifecycle.Event> result = TrainingRecords
			.apply(TrainingModuleLifecycle.TABLE, module.getStatus(), event, actor, context);
		module.changeStatus(result.to());
		this.records.recordTransition(TrainingModuleLifecycle.RECORD_TYPE, module.id(), result, actor);
		return result;
	}

	/**
	 * Applies an attempt event and runs its side effects: the expiry timer is cancelled, and the
	 * provider's completion of the module is evaluated (a submission's grade is stored on the
	 * attempt before). The caller holds the provider's lock.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<QuizAttemptStatus, QuizAttemptLifecycle.Event> changeAttempt(QuizAttemptEntity attempt,
			QuizAttemptLifecycle.Event event, Actor actor, QuizAttemptLifecycle.Context context) {
		TransitionResult<QuizAttemptStatus, QuizAttemptLifecycle.Event> result = TrainingRecords
			.apply(QuizAttemptLifecycle.TABLE, attempt.getStatus(), event, actor, context);
		attempt.changeStatus(result.to());
		this.attempts.flush();
		this.records.recordTransition(QuizAttemptLifecycle.RECORD_TYPE, attempt.id(), result, actor);
		if (result.sideEffects().contains(QuizAttemptLifecycle.CANCEL_EXPIRY_TIMER)) {
			QuizAttemptExpiry.cancel(this.timers, attempt.id());
		}
		if (result.sideEffects().contains(QuizAttemptLifecycle.EVALUATE_COMPLETION)) {
			this.completions.evaluate(attempt.getProviderId(), attempt.getModuleId(), currentContent(attempt.getModuleId()));
		}
		if (result.sideEffects().contains(QuizAttemptLifecycle.WITHDRAW_COMPLETION)) {
			this.storedCompletions.findByAttemptIdAndStatus(attempt.id(), TrainingCompletionStatus.COMPLETED)
				.ifPresent(completion -> this.completions.withdraw(completion, currentContent(attempt.getModuleId())));
		}
		return result;
	}

	/**
	 * Applies a sign-off event and runs its side effect: the completion resting on it is withdrawn.
	 * The void's own facts are stored before. The caller holds the provider's lock.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<PracticalSignOffStatus, PracticalSignOffLifecycle.Event> changeSignOff(
			PracticalSignOffEntity signOff, PracticalSignOffLifecycle.Event event, Actor actor,
			PracticalSignOffLifecycle.Context context) {
		TransitionResult<PracticalSignOffStatus, PracticalSignOffLifecycle.Event> result = TrainingRecords
			.apply(PracticalSignOffLifecycle.TABLE, signOff.getStatus(), event, actor, context);
		signOff.changeStatus(result.to());
		this.signOffs.flush();
		this.records.recordTransition(PracticalSignOffLifecycle.RECORD_TYPE, signOff.id(), result, actor);
		if (result.sideEffects().contains(PracticalSignOffLifecycle.WITHDRAW_COMPLETION)) {
			this.storedCompletions.findBySignOffIdAndStatus(signOff.id(), TrainingCompletionStatus.COMPLETED)
				.ifPresent(completion -> this.completions.withdraw(completion, currentContent(signOff.getModuleId())));
		}
		return result;
	}

	/** The content of the module's current version (a module with attempts or sign-offs is published). */
	TrainingModuleContent currentContent(UUID moduleId) {
		TrainingModuleEntity module = this.modules.findById(moduleId)
			.orElseThrow(() -> new IllegalStateException("The module is missing"));
		int current = Objects.requireNonNull(module.getCurrentVersion(), "The module is published");
		return ContentCodec.read(this.versions.findByModuleIdAndVersionNumber(moduleId, current)
			.orElseThrow(() -> new IllegalStateException("The module's current version is missing"))
			.getContent());
	}

}
