package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.QuizAttemptLifecycle.Event;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;
import com.homeservice.api.training.persistence.QuizAttemptEntity;
import com.homeservice.api.training.persistence.QuizAttemptRepository;

/**
 * The expiry of an ISSUED attempt (training.yaml Q4): the timer
 * {@code training.quiz-attempt-expiry:<attemptId>}, scheduled when the attempt is issued and due at
 * its {@code expiresAt}, makes it EXPIRED. Its handler runs in the timer's market and transaction
 * and re-checks the attempt first: one that is no longer ISSUED is left alone.
 */
@Configuration(proxyBeanMethods = false)
class QuizAttemptExpiry {

	static final String TARGET_TYPE = "training.quiz-attempt";

	static final String ACTION = "training.quiz-attempt-expiry";

	static TimerTarget target(UUID attemptId) {
		return TimerTarget.of(TARGET_TYPE, attemptId);
	}

	/** The attempt's one expiry timer, due at its stored {@code expiresAt}. */
	static TimerRequest timer(QuizAttemptEntity attempt) {
		return TimerRequest.of(target(attempt.id()), ACTION, attempt.getExpiresAt())
			.withIdempotencyKey(ACTION + ":" + attempt.id());
	}

	/** Cancels the attempt's expiry timer, if it is still scheduled. */
	static void cancel(Timers timers, UUID attemptId) {
		timers.cancel(target(attemptId), ACTION);
	}

	@Bean
	TimerHandler trainingQuizAttemptExpiryHandler(QuizAttemptRepository attempts, ProviderTrainingLocks locks,
			TrainingRecords records, TrainingTransitions transitions) {
		return new TimerHandler() {

			@Override
			public String action() {
				return ACTION;
			}

			@Override
			public void handle(Timer timer) {
				UUID attemptId = timer.target().id();
				attempts.findProviderIdById(attemptId).ifPresent(providerId -> {
					// The provider's lock first, then the row, in the order the provider's requests take them.
					locks.lock(providerId);
					attempts.findForUpdate(attemptId)
						.filter(attempt -> attempt.getStatus() == QuizAttemptStatus.ISSUED)
						.ifPresent(attempt -> {
							if (records.now().isBefore(attempt.getExpiresAt())) {
								throw new IllegalStateException("Quiz attempt " + attemptId + " is not due to expire yet");
							}
							transitions.changeAttempt(attempt, Event.EXPIRE, TrainingRecords.system(),
									new QuizAttemptLifecycle.Context(false));
						});
				});
			}

		};
	}

}
