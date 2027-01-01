package com.homeservice.api.ledger;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.ledger.persistence.EarningHoldJdbcRepository;
import com.homeservice.api.ledger.persistence.EarningJdbcRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Earnings in Admin (ledger.yaml {@code /api/v1/admin/earnings}): the staff list and view, the
 * staff hold and its release, and the reversal with a second approver (maker-checker, Q3). Every
 * change locks the earning (L1), compares the {@code lockVersion} the staff member read (409
 * {@code concurrent-change} otherwise), checks the state before it writes anything, raises the
 * earning's version, and writes the status history and the AuditLog last, in one transaction.
 * The audit entries hold IDs and codes only; the reasons and notes stay on the hold and the
 * reversal request.
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q3) whether a reversal needs a second approver, and above
 * which amount. Placeholder: every staff reversal does, whatever the amount (the cautious choice).
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q4) an earning IN_PAYOUT or PAID is never reversed here
 * (409): how pay paid out in error is recovered is the owner's money and legal question (D1).
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q8) which earnings a staff hold may cover and for how long.
 * Placeholder: PENDING and AVAILABLE ones, with no time limit; a hold never changes the amount.
 * <p>
 * The contract's mirror of a reversal request in identity's approval queue (ONE DECISION CHANNEL)
 * is left out: identity has no owner-decided flag yet, so a mirrored request could be decided
 * through identity's generic {@code decideApproval}. The ledger's request is the only record, and
 * this service the only way to decide it (Follow-ups, as promotions did).
 * <p>
 * Works in the caller's market, which {@code X-Market} names.
 */
@Service
public class EarningAdminService {

	/** The source of staff changes in the status history. */
	static final String SOURCE = "admin";

	/** The status-history event of a new reversal request. */
	static final String REQUEST_EVENT = "REQUEST";

	/** StatusHistory's reason for an approved reversal: this code and the request's ID, never its text. */
	static final String STAFF_REVERSAL = "staff-reversal";

	private static final Set<EarningStatus> HOLDABLE = EnumSet.of(EarningStatus.PENDING, EarningStatus.AVAILABLE);

	private final EarningsService earningsService;

	private final EarningJdbcRepository earnings;

	private final EarningHoldJdbcRepository holds;

	private final StatusHistory statusHistory;

	private final AuditLog auditLog;

	private final Clock clock;

	EarningAdminService(EarningsService earningsService, EarningJdbcRepository earnings, EarningHoldJdbcRepository holds,
			StatusHistory statusHistory, AuditLog auditLog, Clock clock) {
		this.earningsService = earningsService;
		this.earnings = earnings;
		this.holds = holds;
		this.statusHistory = statusHistory;
		this.auditLog = auditLog;
		this.clock = clock;
	}

	/**
	 * One page of the market's earnings, newest work first, matching every filter given.
	 * @throws EarningInvalidCursorException for a cursor this API did not issue
	 */
	@Transactional(readOnly = true)
	public EarningPage list(@Nullable UUID providerId, @Nullable UUID occurrenceId, Collection<EarningStatus> statuses,
			@Nullable Boolean onHold, @Nullable String cursor, int limit) {
		return page(this.earnings, MarketScope.require(), providerId, occurrenceId, statuses, onHold, cursor, limit);
	}

	/** @throws EarningNotFoundException if the market has no such earning */
	@Transactional(readOnly = true)
	public EarningDetailView get(UUID earningId) {
		return detail(MarketScope.require(), this.earningsService.getEarning(earningId));
	}

	/**
	 * Places the earning's staff hold ({@code holdAdminEarning}).
	 * @throws EarningStateConflictException for an earning IN_PAYOUT, PAID or REVERSED, or one that
	 * already has a staff hold
	 * @throws EarningInvalidInputException {@code /reason reason_required} for a blank reason
	 */
	@Transactional
	public EarningDetailView hold(UUID earningId, long lockVersion, String reason, UUID staffUserId) {
		UUID marketId = MarketScope.require();
		EarningView earning = lock(marketId, earningId, lockVersion);
		if (!HOLDABLE.contains(earning.status())) {
			throw new EarningStateConflictException("hold from " + earning.status());
		}
		if (this.holds.openHolds(marketId, earningId).stream().anyMatch(hold -> hold.kind() == EarningHoldKind.STAFF)) {
			throw new EarningStateConflictException("a staff hold already");
		}
		requireText(reason, "/reason", EarningInvalidInputException.REASON_REQUIRED);
		Instant now = this.clock.instant();
		UUID holdId = UuidV7.next();
		this.holds.insertStaffHold(holdId, marketId, earningId, reason.strip(), staffUserId, now);
		EarningView held = this.earningsService.touch(marketId, earning, now);
		this.auditLog.append(new AuditRecord(staff(staffUserId), "ledger.earning.hold-placed",
				EarningTransitions.RECORD_TYPE, earningId.toString(), marketId,
				EarningsService.details(held, "holdId", holdId, "kind", EarningHoldKind.STAFF.name())));
		return detail(marketId, held);
	}

	/**
	 * Removes the earning's staff hold ({@code releaseAdminEarningHold}). If nothing else stops a
	 * PENDING earning and its {@code availableAt} has passed, it is released in the same
	 * transaction.
	 * @throws EarningStateConflictException if the earning has no staff hold
	 */
	@Transactional
	public EarningDetailView releaseHold(UUID earningId, long lockVersion, @Nullable String note, UUID staffUserId) {
		UUID marketId = MarketScope.require();
		EarningView earning = lock(marketId, earningId, lockVersion);
		Instant now = this.clock.instant();
		Actor actor = staff(staffUserId);
		if (!this.holds.releaseStaffHold(marketId, earningId, actor.id(), blankToNull(note), now)) {
			throw new EarningStateConflictException("no staff hold");
		}
		EarningView released = this.earningsService.touch(marketId, earning, now);
		this.auditLog.append(new AuditRecord(actor, "ledger.earning.hold-released", EarningTransitions.RECORD_TYPE,
				earningId.toString(), marketId, EarningsService.details(released, "kind", EarningHoldKind.STAFF.name())));
		return detail(marketId, this.earningsService.releaseIfDue(marketId, released, SOURCE));
	}

	/**
	 * The maker's request to reverse a PENDING or AVAILABLE earning ({@code requestAdminEarningReversal}).
	 * The earning does not move on while it waits.
	 * @throws EarningStateConflictException for an earning IN_PAYOUT, PAID or REVERSED (Q4), or one
	 * with a request already waiting
	 * @throws EarningInvalidInputException {@code /reason reason_required} for a blank reason
	 */
	@Transactional
	public EarningDetailView requestReversal(UUID earningId, long lockVersion, String reason, UUID staffUserId) {
		UUID marketId = MarketScope.require();
		EarningView earning = lock(marketId, earningId, lockVersion);
		if (!HOLDABLE.contains(earning.status())) {
			throw new EarningStateConflictException("reversal from " + earning.status());
		}
		if (earning.reversalWaiting()) {
			throw new EarningStateConflictException("a reversal request waits already");
		}
		requireText(reason, "/reason", EarningInvalidInputException.REASON_REQUIRED);
		Instant now = this.clock.instant();
		Actor actor = staff(staffUserId);
		UUID requestId = UuidV7.next();
		this.holds.insertReversal(requestId, marketId, earningId, reason.strip(), staffUserId, now);
		EarningView waiting = this.earningsService.touch(marketId, earning, now);
		this.statusHistory.recordTransition(StatusChange.created(EarningReversalTransitions.RECORD_TYPE, requestId,
				marketId, EarningReversalStatus.PENDING_APPROVAL, REQUEST_EVENT, actor, SOURCE, null, now));
		this.auditLog.append(new AuditRecord(actor, "ledger.earning.reversal-requested", EarningTransitions.RECORD_TYPE,
				earningId.toString(), marketId, EarningsService.details(waiting, "reversalRequestId", requestId)));
		return detail(marketId, waiting);
	}

	/**
	 * The checker's decision on the earning's waiting reversal request ({@code decideAdminEarningReversal}).
	 * APPROVE reverses the earning (PENDING|AVAILABLE -reverse-> REVERSED, posted and audited) and
	 * ends its holds; REJECT leaves it as it was and releases it if nothing else stops it and its
	 * {@code availableAt} has passed.
	 * @throws EarningStateConflictException if no request waits
	 * @throws EarningReversalMakerCannotDecideException if the checker is the maker
	 * @throws EarningInvalidInputException {@code /note note_required} for a rejection without a note
	 */
	@Transactional
	public EarningDetailView decideReversal(UUID earningId, long lockVersion, boolean approve, @Nullable String note,
			UUID staffUserId) {
		UUID marketId = MarketScope.require();
		EarningView earning = lock(marketId, earningId, lockVersion);
		EarningReversalView request = this.holds.latestReversal(marketId, earningId)
			.filter(latest -> latest.status() == EarningReversalStatus.PENDING_APPROVAL)
			.orElseThrow(() -> new EarningStateConflictException("no reversal request waits"));
		if (request.requestedBy().equals(staffUserId)) {
			throw new EarningReversalMakerCannotDecideException();
		}
		String decisionNote = blankToNull(note);
		if (!approve && decisionNote == null) {
			throw new EarningInvalidInputException("/note", EarningInvalidInputException.NOTE_REQUIRED);
		}
		Actor actor = staff(staffUserId);
		Instant now = this.clock.instant();
		TransitionResult<EarningReversalStatus, EarningReversalEvent> decided;
		try {
			decided = EarningReversalTransitions.TABLE.apply(request.status(),
					approve ? EarningReversalEvent.APPROVE : EarningReversalEvent.REJECT, actor,
					new EarningReversalTransitions.Context(decisionNote));
		}
		catch (TransitionRejectedException ex) {
			throw new EarningStateConflictException(ex);
		}
		if (!this.holds.decideReversal(marketId, request.id(), request.version(), decided.to(), staffUserId,
				decisionNote, now)) {
			throw new OptimisticLockingFailureException("Reversal request " + request.id() + " changed concurrently");
		}
		EarningView after;
		if (approve) {
			// The reversal of the earning: the request no longer waits, so the earning is read again.
			EarningView current = this.earningsService.requireEarning(marketId, earningId);
			after = this.earningsService
				.transition(marketId, current, EarningEvent.REVERSE, actor, SOURCE, STAFF_REVERSAL + ":" + request.id(),
						Map.of("reversalRequestId", request.id().toString(), "makerId",
								request.requestedBy().toString(), "decision", decided.to().name()))
				.earning();
			this.holds.releaseAll(marketId, earningId, actor.id(), "earning-reversed", now);
		}
		else {
			after = this.earningsService.touch(marketId, earning, now);
			this.auditLog.append(new AuditRecord(actor, "ledger.earning.reversal-rejected",
					EarningTransitions.RECORD_TYPE, earningId.toString(), marketId,
					EarningsService.details(after, "reversalRequestId", request.id(), "decision", decided.to().name())));
			after = this.earningsService.releaseIfDue(marketId, after, SOURCE);
		}
		this.statusHistory.recordTransition(EarningReversalTransitions.RECORD_TYPE, request.id(), marketId, decided,
				SOURCE, null, now);
		return detail(marketId, this.earningsService.requireEarning(marketId, after.id()));
	}

	static EarningPage page(EarningJdbcRepository earnings, UUID marketId, @Nullable UUID providerId,
			@Nullable UUID occurrenceId, Collection<EarningStatus> statuses, @Nullable Boolean onHold,
			@Nullable String cursor, int limit) {
		EarningCursor.Position after = EarningCursor.position(cursor);
		Set<EarningStatus> wanted = statuses.isEmpty() ? EnumSet.noneOf(EarningStatus.class) : EnumSet.copyOf(statuses);
		List<EarningView> found = earnings.page(marketId, providerId, occurrenceId, wanted, onHold,
				(after != null) ? after.workCompletedAt() : null, (after != null) ? after.id() : null, limit + 1);
		if (found.size() <= limit) {
			return new EarningPage(found, null);
		}
		List<EarningView> items = found.subList(0, limit);
		return new EarningPage(items, EarningCursor.encode(items.getLast()));
	}

	private EarningView lock(UUID marketId, UUID earningId, long lockVersion) {
		EarningView earning = this.earnings.lock(marketId, earningId)
			.orElseThrow(() -> new EarningNotFoundException(earningId));
		if (earning.version() != lockVersion) {
			throw new OptimisticLockingFailureException("Earning " + earningId + " changed since it was read");
		}
		return earning;
	}

	private EarningDetailView detail(UUID marketId, EarningView earning) {
		return new EarningDetailView(earning, this.holds.openHolds(marketId, earning.id()),
				this.holds.latestReversal(marketId, earning.id()).orElse(null));
	}

	private static Actor staff(UUID staffUserId) {
		return Actor.staff(staffUserId.toString());
	}

	private static void requireText(@Nullable String text, String pointer, String code) {
		if (text == null || text.isBlank()) {
			throw new EarningInvalidInputException(pointer, code);
		}
	}

	private static @Nullable String blankToNull(@Nullable String text) {
		return (text == null || text.isBlank()) ? null : text.strip();
	}

}
