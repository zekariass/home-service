package com.homeservice.api.scheduling.agreement;

import java.util.Optional;
import java.util.function.Consumer;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.scheduling.persistence.AgreementEntity;
import com.homeservice.api.scheduling.persistence.AgreementRepository;
import com.homeservice.api.scheduling.persistence.ChangeRequestRepository;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerHandler;

/**
 * The module's durable timers (P0.10). Each handler runs in the timer's market, inside the
 * transaction that marks the timer fired, and re-checks the record before it acts.
 */
@Configuration(proxyBeanMethods = false)
class SchedulingTimerHandlers {

	/** The next run of rolling generation, unless the agreement ended or a later run superseded it. */
	@Bean
	TimerHandler agreementGenerationTimerHandler(AgreementRepository agreements, AgreementService service) {
		return handler(OccurrenceGenerator.ACTION, timer -> {
			Optional<AgreementEntity> agreement = agreements.findById(timer.target().id());
			if (agreement.isEmpty() || agreement.get().getStatus().isTerminal()
					|| !Integer.toString(agreement.get().getGenerationNumber())
						.equals(timer.payload().get(OccurrenceGenerator.GENERATION))) {
				return;
			}
			service.generate(agreement.get().id(), Actor.system("occurrence-generation"), "system");
		});
	}

	/** A pause starts: see {@link ChangeRequestService#startPause}. */
	@Bean
	TimerHandler pauseStartTimerHandler(ChangeRequestService service) {
		return handler(ChangeRequestService.PAUSE_START_ACTION, timer -> service.startPause(timer.target().id()));
	}

	/**
	 * A pause ends: see {@link ChangeRequestService#endPause}. (An unpaid cycle, Plan P1.R1, holds
	 * visits without pausing the agreement, so this never ends it.)
	 */
	@Bean
	TimerHandler pauseEndTimerHandler(ChangeRequestService service) {
		return handler(ChangeRequestService.PAUSE_END_ACTION, timer -> service.endPause(timer.target().id()));
	}

	/** A change request nobody decided in time expires. */
	@Bean
	TimerHandler changeRequestExpiryTimerHandler(ChangeRequestRepository requests, ChangeRequestService service) {
		return handler(ChangeRequestService.EXPIRE_ACTION, timer -> {
			if (requests.existsById(timer.target().id())) {
				service.expire(timer.target().id());
			}
		});
	}

	private static TimerHandler handler(String action, Consumer<Timer> work) {
		return new TimerHandler() {

			@Override
			public String action() {
				return action;
			}

			@Override
			public void handle(Timer timer) {
				work.accept(timer);
			}

		};
	}

}
