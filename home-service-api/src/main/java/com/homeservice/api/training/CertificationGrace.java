package com.homeservice.api.training;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;

import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;

/**
 * The grace period of a path change (training.yaml Q14, "PATH CHANGES AND RETIRED MODULES"): when an
 * approved change adds modules to what an awarded level rests on, the provider has the market's
 * {@code certificationGraceDays} to complete them. The timer
 * {@code training.certification-grace:<awardId>:<pathVersion>}, scheduled in the approval's
 * transaction with the modules still missing as its payload, ends the award as EXPIRED at the
 * deadline when one of them is still required for the level and still not COMPLETED
 * ({@link CertificationAwards#endGracePeriod}); otherwise it does nothing. Each path version that
 * adds modules gives them their own deadline, so the key names one deadline for ever.
 * <p>
 * <b>Locks.</b> As {@link CertificationExpiry}: the handler runs while the timer engine holds the
 * timer's row, so it only tries the provider's lock and, when a request holds it, throws to be
 * retried later; then it locks the award's row and re-checks its state.
 */
@Configuration(proxyBeanMethods = false)
class CertificationGrace {

	static final String ACTION = "training.certification-grace";

	static final String MODULES = "moduleIds";

	static final String PATH_VERSION = "pathVersion";

	static TimerTarget target(UUID awardId) {
		return TimerTarget.of(CertificationAwardLifecycle.RECORD_TYPE, awardId);
	}

	/** The award's grace timer for the modules one path version added. */
	static TimerRequest timer(UUID awardId, int pathVersion, Instant dueAt, List<UUID> moduleIds) {
		return TimerRequest.of(target(awardId), ACTION, dueAt)
			.withPayload(Map.of(PATH_VERSION, Integer.toString(pathVersion), MODULES,
					moduleIds.stream().map(UUID::toString).sorted().collect(Collectors.joining(","))))
			.withIdempotencyKey(ACTION + ":" + awardId + ":" + pathVersion);
	}

	static List<UUID> modules(Timer timer) {
		String ids = timer.payload().getOrDefault(MODULES, "");
		return ids.isEmpty() ? List.of() : Arrays.stream(ids.split(",")).map(UUID::fromString).toList();
	}

	@Bean
	TimerHandler trainingCertificationGraceHandler(CertificationAwardRepository awards, ProviderTrainingLocks locks,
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
					// The timer engine holds this timer's row already: never wait for the provider's lock.
					if (!locks.tryLock(providerId)) {
						throw new CannotAcquireLockException("Provider " + providerId
								+ " is busy with a training request; the grace period of certification award "
								+ awardId + " is retried");
					}
					awards.findForUpdate(awardId)
						.filter(award -> award.getStatus() == CertificationAwardStatus.ACTIVE)
						.ifPresent(award -> engine.endGracePeriod(award, modules(timer), timer.dueAt()));
				});
			}

		};
	}

}
