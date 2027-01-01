package com.homeservice.api.promotions;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.events.MarketEvent;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * What every promotions service needs around its records: the clock, the market and its currency,
 * the status history, the AuditLog and event publication (LOCK ORDER step 7: called last in each
 * transaction). Works in the caller's market scope and transaction.
 */
@Component
class PromotionRecords {

	static final String STAFF_SOURCE = "admin-console";

	static final String CUSTOMER_SOURCE = "customer-checkout";

	static final String SYSTEM_SOURCE = "promotions-module";

	static final String BILLING_SOURCE = "billing-checkout";

	/** The system actor's name for what the promotions module does by itself (expiries, releases). */
	static final String SYSTEM_NAME = "promotions";

	private final Clock clock;

	private final StatusHistory history;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final MarketService markets;

	private final CurrencyDefinitions currencies;

	PromotionRecords(Clock clock, StatusHistory history, AuditLog audit, ApplicationEventPublisher events,
			MarketService markets, CurrencyDefinitions currencies) {
		this.clock = clock;
		this.history = history;
		this.audit = audit;
		this.events = events;
		this.markets = markets;
		this.currencies = currencies;
	}

	/** The server's time, to the microsecond PostgreSQL stores. */
	Instant now() {
		return this.clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	MarketView market() {
		return this.markets.currentMarket();
	}

	CurrencyDefinition currency(String code) {
		return this.currencies.require(code);
	}

	static String sourceOf(Actor actor) {
		return switch (actor.type()) {
			case CUSTOMER -> CUSTOMER_SOURCE;
			case STAFF -> STAFF_SOURCE;
			default -> SYSTEM_SOURCE;
		};
	}

	static Actor system() {
		return Actor.system(SYSTEM_NAME);
	}

	/**
	 * Locks the row ({@code FOR UPDATE}) and reads it again into the instance in the persistence
	 * context, in the current market; null if the market has no such row. A lock query alone would
	 * not do: on an instance this transaction read before a concurrent change committed, Hibernate
	 * compares the versions and throws an optimistic-lock failure instead of returning the row, so a
	 * start racing a release would be answered as a concurrent change, not as the amount changed.
	 * The persistence context is flushed first, so the refresh never discards a change this
	 * transaction made; a row this transaction has already locked is not read again.
	 */
	static <T> @Nullable T lockFresh(EntityManager entityManager, Class<T> type, UUID id) {
		MarketScope.require();
		T entity = entityManager.find(type, id);
		if (entity != null && entityManager.getLockMode(entity) != LockModeType.PESSIMISTIC_WRITE) {
			entityManager.flush();
			entityManager.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
		}
		return entity;
	}

	/** Applies a table's event; a rejection is answered as a state conflict (409). */
	static <S extends Enum<S>, E extends Enum<E>, C> TransitionResult<S, E> apply(TransitionTable<S, E, C> table,
			S current, E event, Actor actor, C context) {
		try {
			return table.apply(current, event, actor, context);
		}
		catch (TransitionRejectedException rejection) {
			throw new PromotionStateConflictException(rejection);
		}
	}

	void recordCreated(String recordType, UUID recordId, Enum<?> initialStatus, String event, Actor actor,
			String source) {
		this.history.recordTransition(StatusChange.created(recordType, recordId, MarketScope.require(), initialStatus,
				event, actor, source, null, now()));
	}

	void recordTransition(String recordType, UUID recordId, TransitionResult<?, ?> result, String source,
			@Nullable String reason) {
		this.history.recordTransition(recordType, recordId, MarketScope.require(), result, source, reason, now());
	}

	/**
	 * Appends to the market's AuditLog. Details are codes, IDs, numbers and hashes only, never free
	 * text (staff notes stay on the record).
	 */
	void audit(Actor actor, String action, String targetType, UUID targetId, Map<String, ?> details) {
		this.audit.append(new AuditRecord(actor, action, targetType, targetId.toString(), MarketScope.require(),
				details));
	}

	void publish(MarketEvent event) {
		this.events.publishEvent(event);
	}

}
