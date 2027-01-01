package com.homeservice.api.ledger;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.ledger.persistence.EarningHoldJdbcRepository;
import com.homeservice.api.ledger.persistence.EarningJdbcRepository;
import com.homeservice.api.ledger.persistence.LedgerJdbcRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Provider earnings (Design §10.8): records an earning and moves it through its states with
 * {@link EarningTransitions#TABLE}. Every status change, its status-history row and its ledger
 * transaction commit together, so an earning's state and the provider's balances never disagree.
 * <p>
 * The amounts come from the pay rules (P0.24); this service only applies the market's
 * withholding and hold ({@link LedgerPolicy}, illustrative until decided).
 * <p>
 * <b>The dispute window</b> (ledger.yaml). An earning is recorded PENDING with
 * {@code availableAt = workCompletedAt + earningsHoldPeriod}, and a timer scheduled in the same
 * transaction releases it at {@code availableAt} ({@link EarningReleaseTimerHandler}) unless a
 * hold or a waiting reversal request stops it. Whenever the last thing stopping a PENDING earning
 * ends after {@code availableAt}, the earning is released in that same transaction
 * ({@link #releaseIfDue}); before it, the timer releases it as usual.
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q2) whether a missing customer confirmation, or an issue
 * the customer reports, should start the window later or hold the earning, and whether a
 * late-cancellation share's window should start at the visit's scheduled time instead.
 * Placeholder: no; only the holds stop an earning, and the window starts at the
 * {@code workCompletedAt} the caller gives (for a share, when it is recorded).
 * <p>
 * <b>Holds by record</b> ({@link #holdForRecord}, {@link #releaseRecordHold}): another module's
 * record (support's open guarantee claim, fulfilment's check-in awaiting verification) holds the
 * PENDING earnings of a visit, and releases them when it ends.
 * <p>
 * <b>Lock order</b> (the ledger's part of the cross-module order): (0) timers (the release timer's
 * row, held by the timer engine while its handler runs; a new release timer is inserted last, under
 * its earning's lock, with a new key, so it never waits); (L1) the earning rows, in ascending ID
 * order when there are several; (L2) the earning's hold and reversal rows, only under its lock; (L3)
 * the ledger accounts and transactions (the posting); then StatusHistory and the AuditLog last. The
 * release timer only try-locks (L1) ({@code SKIP LOCKED}) and retries while a request holds it.
 * Callers from other modules take their own locks first (fulfilment's visit row, for example) and
 * call the ledger after them.
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link MarketScope}, entered before the transaction
 * starts, and throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException}
 * without one.
 */
@Service
public class EarningsService {

	/** The status-history event of a newly recorded earning. */
	static final String RECORD_EVENT = "RECORD";

	/** The timer action that releases an earning at the end of its dispute window. */
	static final String RELEASE_ACTION = "ledger.earning.release";

	/** Who releases an earning when its window ends or its last hold ends. */
	static final Actor RELEASER = Actor.system("ledger-earning-release");

	private final EarningJdbcRepository earnings;

	private final EarningHoldJdbcRepository holds;

	private final LedgerJdbcRepository ledger;

	private final LedgerPoster poster;

	private final LedgerProperties properties;

	private final CurrencyDefinitions currencies;

	private final StatusHistory statusHistory;

	private final AuditLog auditLog;

	private final Timers timers;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	EarningsService(EarningJdbcRepository earnings, EarningHoldJdbcRepository holds, LedgerJdbcRepository ledger,
			LedgerPoster poster, LedgerProperties properties, CurrencyDefinitions currencies,
			StatusHistory statusHistory, AuditLog auditLog, Timers timers, ApplicationEventPublisher events,
			Clock clock) {
		this.earnings = earnings;
		this.holds = holds;
		this.ledger = ledger;
		this.poster = poster;
		this.properties = properties;
		this.currencies = currencies;
		this.statusHistory = statusHistory;
		this.auditLog = auditLog;
		this.timers = timers;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * Records a provider's earning as {@link EarningStatus#PENDING}, posts its accrual
	 * ({@code earning-accrued}) and schedules its release at the end of its dispute window. The
	 * market's withholding is deducted from the gross pay, and the earning becomes available once
	 * its hold after {@link NewEarning#workCompletedAt()} is over. Recording the same source key
	 * again returns the first earning.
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
		earning.payLines().forEach(line -> line.amount().requireAligned(currency));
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
		this.timers.schedule(releaseTimer(recorded));
		return recorded;
	}

	/**
	 * Why {@link #recordEarning} would refuse this earning, found without recording anything and
	 * without throwing: a caller that records several earnings in one transaction (a visit's
	 * assignments) asks first and records the others, because a refusal thrown by
	 * {@link #recordEarning} marks the caller's whole transaction for rollback.
	 * @return the refusal, or empty if {@link #recordEarning} would record it or return the earning
	 * already recorded with its source key
	 */
	@Transactional(readOnly = true)
	public Optional<EarningRefusal> refusalOf(NewEarning earning) {
		Objects.requireNonNull(earning, "earning");
		UUID marketId = MarketScope.require();
		CurrencyDefinition currency = this.currencies.require(earning.gross().currency());
		if (!earning.gross().isAlignedTo(currency)
				|| earning.payLines().stream().anyMatch(line -> !line.amount().isAlignedTo(currency))) {
			return Optional.of(EarningRefusal.AMOUNT_NOT_ALIGNED);
		}
		Money withheld = this.properties.policyFor(marketId).withholdingOn(earning.gross(), currency);
		if (!earning.gross().minus(withheld).isPositive()) {
			return Optional.of(EarningRefusal.NET_NOT_POSITIVE);
		}
		return this.earnings.findBySourceKey(marketId, earning.sourceKey())
			.filter(existing -> !existing.matches(earning))
			.map(existing -> EarningRefusal.IDEMPOTENCY_CONFLICT);
	}

	/**
	 * Applies {@code event} to an earning through {@link EarningTransitions#TABLE}: stores the new
	 * status, records it in the status history, and runs the row's side effects (the ledger
	 * posting, and the audit entry for a reversal), all in one transaction. The earning is locked
	 * for the transaction, so concurrent events on one earning apply one after the other. RELEASE
	 * and ADD_TO_PAYOUT are refused while a hold or a waiting reversal request stops the earning
	 * (guard {@code not-held}).
	 * <p>
	 * <b>Not idempotent per business event.</b> Applying the same event twice is a second
	 * transition (rejected by the table if the earning has already left the state, applied again
	 * if it has come back, for example ADD_TO_PAYOUT after a failed payout). Event consumers wrap
	 * the call in {@code ProcessedEvents.processOnce} (shared events, P0.10) with the event's ID,
	 * or treat "already in the target state" as done.
	 * <p>
	 * <b>REVERSE only as SYSTEM.</b> A staff member's reversal needs a second approver
	 * (maker-checker, ledger.yaml Q3), so it goes through {@link EarningAdminService} and never
	 * through this method.
	 * @param source the channel, in lower-case kebab case, for example {@code admin-console}
	 * @param reason why, required for {@link EarningEvent#REVERSE} (never personal data)
	 * @throws EarningNotFoundException if the market has no such earning
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * refuses the event; nothing is written
	 * @throws IllegalArgumentException for REVERSE by a STAFF actor; nothing is written
	 */
	@Transactional
	public EarningTransitionOutcome apply(UUID earningId, EarningEvent event, Actor actor, String source,
			@Nullable String reason) {
		Objects.requireNonNull(event, "event");
		Objects.requireNonNull(actor, "actor");
		if (event == EarningEvent.REVERSE && actor.type() == ActorType.STAFF) {
			// The table allows STAFF and SYSTEM; every other actor is refused by the table.
			throw new IllegalArgumentException(
					"A staff reversal needs a second approver: it goes through EarningAdminService, not apply");
		}
		UUID marketId = MarketScope.require();
		EarningView before = this.earnings.lock(marketId, earningId)
			.orElseThrow(() -> new EarningNotFoundException(earningId));
		return transition(marketId, before, event, actor, source, reason, Map.of());
	}

	/**
	 * Holds the visit's PENDING earnings for another module's record (ledger.yaml, HOLDS: RECORD),
	 * for example support's open guarantee claim ({@code support.guarantee-claim}) or fulfilment's
	 * check-in awaiting verification: they are not released at {@code availableAt} until the record
	 * releases them ({@link #releaseRecordHold}). Earnings already released are left as they are:
	 * nothing is taken back (V0-C Q13, accepted). Holding again for the same record changes nothing.
	 * @return how many earnings it now holds that it did not hold before
	 */
	@Transactional
	public int holdForRecord(UUID occurrenceId, LedgerReference holder, Actor actor, String source) {
		Objects.requireNonNull(holder, "holder");
		Objects.requireNonNull(actor, "actor");
		UUID marketId = MarketScope.require();
		Instant now = this.clock.instant();
		int placed = 0;
		for (EarningView earning : this.earnings.lockByOccurrence(marketId, occurrenceId)) {
			if (earning.status() != EarningStatus.PENDING) {
				continue;
			}
			UUID holdId = UuidV7.next();
			if (this.holds.insertRecordHold(holdId, marketId, earning.id(), holder, now)) {
				touch(marketId, earning, now);
				this.auditLog.append(new AuditRecord(actor, "ledger.earning.record-hold-placed",
						EarningTransitions.RECORD_TYPE, earning.id().toString(), marketId,
						details(earning, "holdId", holdId, "holder", holder.toString(), "source", source)));
				placed++;
			}
		}
		return placed;
	}

	/**
	 * Releases every hold of another module's record (ledger.yaml, HOLDS: RECORD). An earning that
	 * nothing else stops is released in the same transaction if its {@code availableAt} has passed;
	 * before it, its timer releases it then. Releasing a record that holds nothing does nothing.
	 * @return how many holds were released
	 */
	@Transactional
	public int releaseRecordHold(LedgerReference holder, Actor actor, String source) {
		Objects.requireNonNull(holder, "holder");
		Objects.requireNonNull(actor, "actor");
		UUID marketId = MarketScope.require();
		Instant now = this.clock.instant();
		int released = 0;
		for (EarningView earning : this.earnings.lockAll(marketId, this.holds.earningsHeldBy(marketId, holder))) {
			if (this.holds.releaseRecordHold(marketId, earning.id(), holder, actor.id(), now)) {
				EarningView touched = touch(marketId, earning, now);
				this.auditLog.append(new AuditRecord(actor, "ledger.earning.record-hold-released",
						EarningTransitions.RECORD_TYPE, earning.id().toString(), marketId,
						details(earning, "holder", holder.toString(), "source", source)));
				releaseIfDue(marketId, touched, source);
				released++;
			}
		}
		return released;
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

	/**
	 * The release timer's work, in the timer's transaction and market: releases the earning if it
	 * is still PENDING, nothing holds it and its window has ended. It only try-locks the earning and
	 * throws to be retried while a request holds it, and while the window has not ended (fired early,
	 * for example by clock skew), held or not: a timer that finished early would leave the earning
	 * without a release once its hold ends.
	 */
	void releaseOnTimer(UUID earningId) {
		UUID marketId = MarketScope.require();
		Optional<EarningView> locked = this.earnings.tryLock(marketId, earningId);
		if (locked.isEmpty()) {
			if (this.earnings.find(marketId, earningId).isPresent()) {
				throw new EarningReleaseBusyException(earningId);
			}
			return;
		}
		EarningView earning = locked.get();
		if (earning.status() == EarningStatus.PENDING && this.clock.instant().isBefore(earning.availableAt())) {
			// Fired early: retried until the window has ended.
			throw new EarningReleaseBusyException(earningId);
		}
		releaseIfDue(marketId, earning, "ledger-timer");
	}

	/**
	 * Releases a locked earning (PENDING -release-> AVAILABLE, as {@link #RELEASER}) if it is
	 * PENDING, nothing stops it and its {@code availableAt} has passed. If nothing stops it but its
	 * {@code availableAt} is still ahead, makes sure its release timer is scheduled
	 * ({@link #keepReleaseTimer}). Otherwise does nothing.
	 * @param earning the earning, locked and read under the lock
	 * @return the earning after any release
	 */
	EarningView releaseIfDue(UUID marketId, EarningView earning, String source) {
		if (earning.status() != EarningStatus.PENDING || earning.held()) {
			return earning;
		}
		if (this.clock.instant().isBefore(earning.availableAt())) {
			keepReleaseTimer(earning);
			return earning;
		}
		return transition(marketId, earning, EarningEvent.RELEASE, RELEASER, source, null, Map.of()).earning();
	}

	/**
	 * Makes sure a PENDING earning's release timer is scheduled for its {@code availableAt}: schedules
	 * it if it has none (an earning recorded before release timers existed), and brings back one
	 * that is DEAD (it failed on every attempt, for example while busy) or CANCELLED. A FIRED timer
	 * ran at or after {@code availableAt} ({@link #releaseOnTimer} retries before it), so this is only
	 * asked before it. Under the earning's lock; it never waits for a running handler, whose timer is
	 * still SCHEDULED and is left alone.
	 */
	private void keepReleaseTimer(EarningView earning) {
		Timer timer = this.timers.schedule(releaseTimer(earning));
		if (timer.status() == TimerStatus.DEAD || timer.status() == TimerStatus.CANCELLED) {
			this.timers.reschedule(timer.id(), earning.availableAt());
		}
	}

	/**
	 * The earning's release timer. The due time is the stored {@code availableAt}, so a repeat of its
	 * key asks for the same timer.
	 */
	private static TimerRequest releaseTimer(EarningView earning) {
		return TimerRequest.of(TimerTarget.of(EarningTransitions.RECORD_TYPE, earning.id()), RELEASE_ACTION,
				earning.availableAt()).withIdempotencyKey(RELEASE_ACTION + ":" + earning.id());
	}

	/**
	 * Applies {@code event} to a locked earning: the table, the status, its history, its posting,
	 * the audit entry of a reversal (with {@code auditDetails} added) and the event.
	 */
	EarningTransitionOutcome transition(UUID marketId, EarningView before, EarningEvent event, Actor actor,
			String source, @Nullable String reason, Map<String, String> auditDetails) {
		Instant now = this.clock.instant();
		TransitionResult<EarningStatus, EarningEvent> result = EarningTransitions.TABLE.apply(before.status(), event,
				actor, new EarningContext(now, before.availableAt(), reason, before.held()));
		if (!this.earnings.updateStatus(marketId, before.id(), before.version(), result.to(), now)) {
			throw new OptimisticLockingFailureException("Earning " + before.id() + " changed concurrently");
		}
		this.statusHistory.recordTransition(EarningTransitions.RECORD_TYPE, before.id(), marketId, result, source,
				reason, now);
		EarningView after = requireEarning(marketId, before.id());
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
				this.auditLog.append(auditRecord(after, result, marketId, posting, auditDetails));
			}
			else if (!sideEffect.equals(EarningTransitions.POST_TO_LEDGER)) {
				throw new IllegalStateException("Unknown side effect " + sideEffect + " in " + result.table());
			}
		}
		this.events.publishEvent(new EarningStatusChanged(UuidV7.next(), marketId, after.id(), after.providerId(),
				result.from(), result.to()));
		return new EarningTransitionOutcome(after, result, posting);
	}

	/**
	 * Raises a locked earning's version without changing its status (a hold or a reversal request
	 * changed) and reads it again.
	 */
	EarningView touch(UUID marketId, EarningView earning, Instant now) {
		if (!this.earnings.touch(marketId, earning.id(), earning.version(), now)) {
			throw new OptimisticLockingFailureException("Earning " + earning.id() + " changed concurrently");
		}
		return requireEarning(marketId, earning.id());
	}

	EarningView requireEarning(UUID marketId, UUID earningId) {
		return this.earnings.find(marketId, earningId).orElseThrow(() -> new EarningNotFoundException(earningId));
	}

	/** Audit details of an earning: its reference and the given IDs and codes, never text or amounts. */
	static Map<String, Object> details(EarningView earning, Object... keysAndValues) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("earningReference", earning.reference().toString());
		details.put("status", earning.status().name());
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			details.put(String.valueOf(keysAndValues[i]), String.valueOf(keysAndValues[i + 1]));
		}
		return details;
	}

	private static AuditRecord auditRecord(EarningView earning, TransitionResult<EarningStatus, EarningEvent> result,
			UUID marketId, LedgerTransactionView posting, Map<String, String> extra) {
		// IDs and codes only (ledger.yaml, EVENTS AND AUDIT): never a reason's text or an amount.
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("event", result.event().name());
		details.put("fromStatus", result.from().name());
		details.put("toStatus", result.to().name());
		details.put("earningReference", earning.reference().toString());
		details.put("providerId", earning.providerId().toString());
		details.put("currency", earning.currency());
		details.put("postingTransactionId", posting.id().toString());
		details.putAll(extra);
		return new AuditRecord(result.actor(), "ledger.earning." + result.to().name().toLowerCase(Locale.ROOT),
				EarningTransitions.RECORD_TYPE, earning.id().toString(), marketId, details);
	}

}
