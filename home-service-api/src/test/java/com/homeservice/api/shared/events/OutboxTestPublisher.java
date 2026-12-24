package com.homeservice.api.shared.events;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes {@link OutboxTestEvent}s the way a module's application service does: inside its
 * transaction. Test-only bean, found by component scanning of the test classpath.
 */
@Component
public class OutboxTestPublisher {

	private final ApplicationEventPublisher events;

	OutboxTestPublisher(ApplicationEventPublisher events) {
		this.events = events;
	}

	@Transactional
	public void publish(OutboxTestEvent event) {
		events.publishEvent(event);
	}

	/** Publishes, then fails, so the transaction rolls back. */
	@Transactional
	public void publishAndFail(OutboxTestEvent event) {
		events.publishEvent(event);
		throw new SimulatedFailure();
	}

	static class SimulatedFailure extends RuntimeException {

		SimulatedFailure() {
			super("simulated failure after publishing");
		}

	}

}
