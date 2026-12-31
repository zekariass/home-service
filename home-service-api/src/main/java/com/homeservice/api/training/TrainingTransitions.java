package com.homeservice.api.training;

import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;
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

	TrainingTransitions(TrainingRecords records, QuizAttemptRepository attempts, TrainingModuleRepository modules,
			TrainingModuleVersionRepository versions, TrainingCompletionRecorder completions, Timers timers) {
		this.records = records;
		this.attempts = attempts;
		this.modules = modules;
		this.versions = versions;
		this.completions = completions;
		this.timers = timers;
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
			TrainingModuleEntity module = this.modules.findById(attempt.getModuleId())
				.orElseThrow(() -> new IllegalStateException("The attempt's module is missing"));
			int current = Objects.requireNonNull(module.getCurrentVersion(), "A module with attempts is published");
			String content = this.versions.findByModuleIdAndVersionNumber(module.id(), current)
				.orElseThrow(() -> new IllegalStateException("The module's current version is missing"))
				.getContent();
			this.completions.evaluate(attempt.getProviderId(), module.id(), ContentCodec.read(content));
		}
		return result;
	}

}
