package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;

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
 * <p>
 * <b>Locks.</b> The handler runs while the timer engine holds the timer's row; the provider's
 * requests take the provider's lock first and then cancel this timer, which waits for that row. So
 * the handler only tries the provider's lock ({@link ProviderTrainingLocks#tryLock}) and, when a
 * request holds it, throws: the timer engine retries it later, and the request goes on.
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
					// The timer engine holds this timer's row already. A request of the provider holds the
					// provider's lock and then cancels this timer, waiting for the row: waiting here for
					// the provider's lock would deadlock, so the timer gives way and is retried later.
					if (!locks.tryLock(providerId)) {
						throw new CannotAcquireLockException("Provider " + providerId
								+ " is busy with a training request; the expiry of quiz attempt " + attemptId
								+ " is retried");
					}
					attempts.findForUpdate(attemptId)
						.filter(attempt -> attempt.getStatus() == QuizAttemptStatus.ISSUED)
						.ifPresent(attempt -> {
							if (records.now().isBefore(attempt.getExpiresAt())) {
								throw new IllegalStateException("Quiz attempt " + attemptId + " is not due to expire yet");
							}
							transitions.changeAttempt(attempt, Event.EXPIRE, TrainingRecords.system(),
									new QuizAttemptLifecycle.Context(false, true));
						});
				});
			}

		};
	}

}
