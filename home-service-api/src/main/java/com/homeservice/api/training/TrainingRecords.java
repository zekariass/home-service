package com.homeservice.api.training;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.events.MarketEvent;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTable;
import com.homeservice.api.training.persistence.TrainingSettingsEntity;
import com.homeservice.api.training.persistence.TrainingSettingsRepository;

/**
 * What every training service needs around its records: the clock, the market's time zone and
 * settings, the status history, the AuditLog and event publication. Works in the caller's market
 * scope and transaction.
 */
@Component
class TrainingRecords {

	static final String STAFF_SOURCE = "admin-console";

	static final String PROVIDER_SOURCE = "provider-app";

	static final String SYSTEM_SOURCE = "training-module";

	/** The system actor's name for what the training module does by itself (expiries, completions). */
	static final String SYSTEM_NAME = "training";

	private final Clock clock;

	private final StatusHistory history;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final MarketService markets;

	private final TrainingSettingsRepository settings;

	TrainingRecords(Clock clock, StatusHistory history, AuditLog audit, ApplicationEventPublisher events,
			MarketService markets, TrainingSettingsRepository settings) {
		this.clock = clock;
		this.history = history;
		this.audit = audit;
		this.events = events;
		this.markets = markets;
		this.settings = settings;
	}

	/**
	 * The server's time, to the microsecond PostgreSQL stores, so a time returned when a record is
	 * made equals the one read back later (a replayed submission or Idempotency-Key answer).
	 */
	Instant now() {
		return this.clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	ZoneId timeZone() {
		return this.markets.currentMarket().timeZone();
	}

	/**
	 * The market's quiz settings.
	 * @throws TrainingStateConflictException if none are configured for the market
	 */
	TrainingSettingsEntity settings() {
		return this.settings.findCurrent()
			.orElseThrow(() -> new TrainingStateConflictException("No training settings for the market"));
	}

	/** Q14: the market's {@code certificationGraceDays}; null without settings or without the value. */
	@Nullable Integer certificationGraceDays() {
		return this.settings.findCurrent().map(TrainingSettingsEntity::getCertificationGraceDays).orElse(null);
	}

	static String sourceOf(Actor actor) {
		return switch (actor.type()) {
			case PROVIDER -> PROVIDER_SOURCE;
			case STAFF -> STAFF_SOURCE;
			default -> SYSTEM_SOURCE;
		};
	}

	static Actor system() {
		return Actor.system(SYSTEM_NAME);
	}

	/** Applies a table's event; a rejection is answered as a state conflict (409). */
	static <S extends Enum<S>, E extends Enum<E>, C> TransitionResult<S, E> apply(TransitionTable<S, E, C> table,
			S current, E event, Actor actor, C context) {
		try {
			return table.apply(current, event, actor, context);
		}
		catch (TransitionRejectedException rejection) {
			throw new TrainingStateConflictException(rejection);
		}
	}

	void recordCreated(String recordType, UUID recordId, Enum<?> initialStatus, String event, Actor actor) {
		this.history.recordTransition(StatusChange.created(recordType, recordId, MarketScope.require(), initialStatus,
				event, actor, sourceOf(actor), null, now()));
	}

	void recordTransition(String recordType, UUID recordId, TransitionResult<?, ?> result, Actor actor) {
		this.history.recordTransition(recordType, recordId, MarketScope.require(), result, sourceOf(actor), null, now());
	}

	/**
	 * Appends to the market's AuditLog. Details are codes, IDs and numbers only, never free text
	 * (notes and reasons stay on the record) and never a result.
	 */
	void audit(Actor actor, String action, String targetType, UUID targetId, Map<String, ?> details) {
		this.audit.append(new AuditRecord(actor, action, targetType, targetId.toString(), MarketScope.require(),
				details));
	}

	void publish(MarketEvent event) {
		this.events.publishEvent(event);
	}

}
