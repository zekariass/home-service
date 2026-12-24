package com.homeservice.api.ledger;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.ledger.persistence.EarningJdbcRepository;
import com.homeservice.api.ledger.persistence.LedgerJdbcRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Provider earnings (Design §10.8): records an earning and moves it through its states with
 * {@link EarningTransitions#TABLE}. Every status change, its status-history row and its ledger
 * transaction commit together, so an earning's state and the provider's balances never disagree.
 * <p>
 * The amounts come from the pay rules (P0.24); this service only applies the market's
 * withholding and hold ({@link LedgerPolicy}, illustrative until decided).
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link MarketScope}, entered before the transaction
 * starts, and throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException}
 * without one.
 */
@Service
public class EarningsService {

	/** The status-history event of a newly recorded earning. */
	static final String RECORD_EVENT = "RECORD";

	private final EarningJdbcRepository earnings;

	private final LedgerJdbcRepository ledger;

	private final LedgerPoster poster;

	private final LedgerProperties properties;

	private final CurrencyDefinitions currencies;

	private final StatusHistory statusHistory;

	private final AuditLog auditLog;

	private final Clock clock;

	EarningsService(EarningJdbcRepository earnings, LedgerJdbcRepository ledger, LedgerPoster poster,
			LedgerProperties properties, CurrencyDefinitions currencies, StatusHistory statusHistory,
			AuditLog auditLog, Clock clock) {
		this.earnings = earnings;
		this.ledger = ledger;
		this.poster = poster;
		this.properties = properties;
		this.currencies = currencies;
		this.statusHistory = statusHistory;
		this.auditLog = auditLog;
		this.clock = clock;
	}

	/**
	 * Records a provider's earning as {@link EarningStatus#PENDING} and posts its accrual
	 * ({@code earning-accrued}). The market's withholding is deducted from the gross pay, and the
	 * earning becomes available once its hold after {@link NewEarning#workCompletedAt()} is over.
	 * Recording the same source key again returns the first earning.
	 * @param source the channel, in lower-case kebab case, for example {@code fulfilment}
	 * @throws ArithmeticException if the gross pay has more decimal places than its currency allows
	 * @throws LedgerIdempotencyConflictException if the source key was recorded with other content
	 */
	@Transactional
	public EarningView recordEarning(NewEarning earning, Actor actor, String source) {
		Objects.requireNonNull(earning, "earning");
		Objects.requireNonNull(actor, "actor");
		UUID marketId = MarketScope.require();
		LedgerPolicy policy = this.properties.policyFor(marketId);
		CurrencyDefinition currency = this.currencies.require(earning.gross().currency());
		Money gross = earning.gross().requireAligned(currency);
		Money withheld = policy.withholdingOn(gross, currency);
		Money net = gross.minus(withheld);
		if (!net.isPositive()) {
			throw new IllegalArgumentException("An earning's net pay after withholding must be positive: " + earning.sourceKey());
		}
		Instant workCompletedAt = earning.workCompletedAt().truncatedTo(ChronoUnit.MICROS);
		Instant now = this.clock.instant();
		UUID id = UuidV7.next();
		if (!this.earnings.insert(id, marketId, earning, EarningStatus.PENDING, withheld, net,
				policy.availableAt(workCompletedAt), now)) {
			EarningView existing = this.earnings.findBySourceKey(marketId, earning.sourceKey())
				.orElseThrow(() -> new IllegalStateException(
						"Source key " + earning.sourceKey() + " conflicted but no earning has it"));
			if (!existing.matches(earning)) {
				throw new LedgerIdempotencyConflictException(earning.sourceKey(),
						"earning " + existing.id() + " has another provider, reference, pay rule, amount or time");
			}
			return existing;
		}
		this.statusHistory.recordTransition(StatusChange.created(EarningTransitions.RECORD_TYPE, id, marketId,
				EarningStatus.PENDING, RECORD_EVENT, actor, source, null, now));
		EarningView recorded = requireEarning(marketId, id);
		this.poster.post(PostingRules.earningAccrued(recorded), actor, null);
		return recorded;
	}

	/**
	 * Applies {@code event} to an earning through {@link EarningTransitions#TABLE}: stores the new
	 * status, records it in the status history, and runs the row's side effects (the ledger
	 * posting, and the audit entry for a reversal), all in one transaction. The earning is locked
	 * for the transaction, so concurrent events on one earning apply one after the other.
	 * <p>
	 * <b>Not idempotent per business event.</b> Applying the same event twice is a second
	 * transition (rejected by the table if the earning has already left the state, applied again
	 * if it has come back, for example ADD_TO_PAYOUT after a failed payout). Event consumers wrap
	 * the call in {@code ProcessedEvents.processOnce} (shared events, P0.10) with the event's ID,
	 * or treat "already in the target state" as done.
	 * @param source the channel, in lower-case kebab case, for example {@code admin-console}
	 * @param reason why, required for {@link EarningEvent#REVERSE} (never personal data)
	 * @throws EarningNotFoundException if the market has no such earning
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * refuses the event; nothing is written
	 */
	@Transactional
	public EarningTransitionOutcome apply(UUID earningId, EarningEvent event, Actor actor, String source,
			@Nullable String reason) {
		Objects.requireNonNull(event, "event");
		Objects.requireNonNull(actor, "actor");
		UUID marketId = MarketScope.require();
		EarningView before = this.earnings.lock(marketId, earningId)
			.orElseThrow(() -> new EarningNotFoundException(earningId));
		Instant now = this.clock.instant();
		TransitionResult<EarningStatus, EarningEvent> result = EarningTransitions.TABLE.apply(before.status(), event,
				actor, new EarningContext(now, before.availableAt(), reason));
		if (!this.earnings.updateStatus(marketId, earningId, before.version(), result.to(), now)) {
			throw new OptimisticLockingFailureException("Earning " + earningId + " changed concurrently");
		}
		this.statusHistory.recordTransition(EarningTransitions.RECORD_TYPE, earningId, marketId, result, source, reason,
				now);
		EarningView after = requireEarning(marketId, earningId);
		// The posting runs first whatever the row's side-effect order, because the audit entry names it.
		if (!result.sideEffects().contains(EarningTransitions.POST_TO_LEDGER)) {
			throw new IllegalStateException("Every earning transition posts to the ledger, but " + result.from() + " --"
					+ event + "--> has no " + EarningTransitions.POST_TO_LEDGER + " side effect");
		}
		LedgerTransactionView posting = this.poster
			.post(PostingRules.earningTransition(before, result.from(), event, after.version()), actor, reason)
			.transaction();
		for (SideEffect sideEffect : result.sideEffects()) {
			if (sideEffect.equals(EarningTransitions.AUDIT)) {
				this.auditLog.append(auditRecord(after, result, marketId, posting));
			}
			else if (!sideEffect.equals(EarningTransitions.POST_TO_LEDGER)) {
				throw new IllegalStateException("Unknown side effect " + sideEffect + " in " + result.table());
			}
		}
		return new EarningTransitionOutcome(after, result, posting);
	}

	/**
	 * @throws EarningNotFoundException if the market has no such earning
	 */
	@Transactional(readOnly = true)
	public EarningView getEarning(UUID earningId) {
		return requireEarning(MarketScope.require(), earningId);
	}

	/** A provider's earnings in the current market, oldest first. */
	@Transactional(readOnly = true)
	public List<EarningView> earningsOf(UUID providerId) {
		return this.earnings.findByProvider(MarketScope.require(), providerId);
	}

	/** The ledger transactions of an earning's lifecycle, in the order they were posted. */
	@Transactional(readOnly = true)
	public List<LedgerTransactionView> postingsOf(UUID earningId) {
		UUID marketId = MarketScope.require();
		requireEarning(marketId, earningId);
		return this.ledger.transactionsOfEarning(marketId, earningId);
	}

	private EarningView requireEarning(UUID marketId, UUID earningId) {
		return this.earnings.find(marketId, earningId).orElseThrow(() -> new EarningNotFoundException(earningId));
	}

	private static AuditRecord auditRecord(EarningView earning, TransitionResult<EarningStatus, EarningEvent> result,
			UUID marketId, LedgerTransactionView posting) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("event", result.event().name());
		details.put("fromStatus", result.from().name());
		details.put("toStatus", result.to().name());
		details.put("providerId", earning.providerId().toString());
		details.put("gross", earning.gross().amount().toPlainString());
		details.put("withheld", earning.withheld().amount().toPlainString());
		details.put("net", earning.net().amount().toPlainString());
		details.put("currency", earning.currency());
		details.put("postingTransactionId", posting.id().toString());
		return new AuditRecord(result.actor(), "ledger.earning." + result.to().name().toLowerCase(Locale.ROOT),
				EarningTransitions.RECORD_TYPE, earning.id().toString(), marketId, details);
	}

}
