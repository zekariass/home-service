package com.homeservice.api.support;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.fulfilment.FulfilmentTestData;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.support.SosAlertLifecycle.Context;
import com.homeservice.api.support.SosAlertLifecycle.Event;
import com.homeservice.api.support.persistence.SosAlertEntity;
import com.homeservice.api.support.persistence.SosAlertRepository;

/**
 * The SOS alert transition table (support.yaml PROVIDER SOS, STATES), tested row by row, guard by
 * guard, actor by actor and for every (state, event) pair without a row (AGENTS.md, state machines),
 * through the service's transition path ({@link SosAlertService#apply} and
 * {@link SosAlertService#record}): the alert stores the new status and the status history records
 * it. No actor but staff may take any row, so a provider can neither cancel nor resolve an alert.
 * Each case runs in a transaction that is rolled back. Fake IDs only.
 */
@IntegrationTest
class SosAlertLifecycleIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final UUID ETHIOPIA = FulfilmentTestData.ETHIOPIA;

	static final TransitionTableTestFactory.Fixtures<SosAlertStatus, Event, Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public Context passingContext(Transition<SosAlertStatus, Event, Context> row) {
			return new Context(true);
		}

		@Override
		public Optional<Context> failingContext(Transition<SosAlertStatus, Event, Context> row) {
			return Optional.of(new Context(false));
		}

		@Override
		public Context anyContext(SosAlertStatus state, Event event) {
			return new Context(true);
		}

		@Override
		public Actor actor(ActorType type) {
			return new Actor(type, (type == ActorType.STAFF || type == ActorType.PROVIDER) ? UuidV7.next().toString()
					: "test-" + type.name());
		}

	};

	@Autowired
	SosAlertService service;

	@Autowired
	SosAlertRepository alerts;

	@Autowired
	StatusHistory history;

	@Autowired
	TransactionTemplate transactions;

	@TestFactory
	Stream<DynamicNode> sosAlertTable() {
		return TransitionTableTestFactory.forTable(SosAlertLifecycle.TABLE, FIXTURES).executor(this::apply).tests();
	}

	/** Creates an alert in {@code from}, with its history, and applies the event. */
	private TransitionResult<SosAlertStatus, Event> apply(SosAlertStatus from, Event event, Actor actor,
			Context context) {
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> {
			status.setRollbackOnly();
			SosAlertEntity alert = new SosAlertEntity(UuidV7.next(), UuidV7.next(), null, NOW);
			if (from == SosAlertStatus.RESOLVED) {
				alert.resolve(SosOutcome.FALSE_ALARM.name(), null, null, UuidV7.next(), NOW, NOW);
			}
			alert.moveTo(from.name());
			SosAlertEntity saved = this.alerts.saveAndFlush(alert);
			this.history.recordTransition(new StatusChange(SosAlertLifecycle.RECORD_TYPE, saved.id(), ETHIOPIA, null,
					from.name(), SosAlertLifecycle.RAISED_EVENT, Actor.system("test"), "test", null, NOW));
			TransitionResult<SosAlertStatus, Event> result;
			try {
				result = SosAlertService.apply(saved, event, actor, context);
			}
			catch (SosAlertStateConflictException conflict) {
				if (conflict.getCause() instanceof TransitionRejectedException rejection) {
					throw rejection;
				}
				throw conflict;
			}
			if (result.to() == SosAlertStatus.RESOLVED) {
				saved.resolve(SosOutcome.PROVIDER_SAFE.name(), null, null, UuidV7.next(), NOW, NOW);
			}
			this.service.record(saved, result, null, NOW);
			this.alerts.saveAndFlush(saved);
			String stored = this.alerts.findById(saved.id()).orElseThrow().getStatus();
			if (!result.to().name().equals(stored)) {
				throw new AssertionError("The alert stored " + stored + ", not " + result.to());
			}
			return result;
		}));
	}

}
