package com.homeservice.api.training;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.training.persistence.CertificationAwardEntity;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;

/**
 * The expiry of an award with an {@code expiresOn} (training.yaml Q6, "CERTIFICATION EXPIRY AND
 * REFRESHERS"):
 * the timer {@code training.certification-expiry:<awardId>}, scheduled with the award and due at
 * the start of the day after {@code expiresOn} in the market's time zone, makes it EXPIRED and
 * lowers the provider's level to their remaining ACTIVE awards. Its handler runs in the timer's
 * market and transaction and re-checks the award first: one that is no longer ACTIVE is left
 * alone.
 * <p>
 * <b>Locks.</b> The handler runs while the timer engine holds the timer's row. A revocation takes
 * the provider's lock first and then cancels this timer, which waits for that row; so the handler
 * only tries the provider's lock ({@link ProviderTrainingLocks#tryLock}) and, when a request holds
 * it, throws: the timer engine retries it later, and the request goes on.
 */
@Configuration(proxyBeanMethods = false)
class CertificationExpiry {

	static final String TARGET_TYPE = CertificationAwardLifecycle.RECORD_TYPE;

	static final String ACTION = "training.certification-expiry";

	static TimerTarget target(UUID awardId) {
		return TimerTarget.of(TARGET_TYPE, awardId);
	}

	/** The start of the day after the last valid day, in the market's time zone. */
	static Instant dueAt(LocalDate expiresOn, ZoneId zone) {
		return expiresOn.plusDays(1).atStartOfDay(zone).toInstant();
	}

	/** The award's one expiry timer, due from its stored {@code expiresOn}. */
	static TimerRequest timer(CertificationAwardEntity award, ZoneId zone) {
		LocalDate expiresOn = Objects.requireNonNull(award.getExpiresOn(), "Only an award with an expiry has a timer");
		return TimerRequest.of(target(award.id()), ACTION, dueAt(expiresOn, zone))
			.withIdempotencyKey(ACTION + ":" + award.id());
	}

	/** Cancels the award's expiry timer, if it is still scheduled. */
	static void cancel(Timers timers, UUID awardId) {
		timers.cancel(target(awardId), ACTION);
	}

	@Bean
	TimerHandler trainingCertificationExpiryHandler(CertificationAwardRepository awards, ProviderTrainingLocks locks,
			CertificationAwards engine) {
		return new TimerHandler() {

			@Override
			public String action() {
				return ACTION;
			}

			@Override
			public void handle(Timer timer) {
				UUID awardId = timer.target().id();
				awards.findProviderIdById(awardId).ifPresent(providerId -> {
					// The timer engine holds this timer's row already. A revocation holds the provider's
					// lock and then cancels this timer, waiting for the row: waiting here for the
					// provider's lock would deadlock, so the timer gives way and is retried later.
					if (!locks.tryLock(providerId)) {
						throw new CannotAcquireLockException("Provider " + providerId
								+ " is busy with a training request; the expiry of certification award " + awardId
								+ " is retried");
					}
					awards.findForUpdate(awardId)
						.filter(award -> award.getStatus() == CertificationAwardStatus.ACTIVE)
						.ifPresent(engine::expire);
				});
			}

		};
	}

}
