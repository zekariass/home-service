package com.homeservice.api.markets;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.markets.MarketSetupTables.GoLiveContext;
import com.homeservice.api.markets.MarketSetupTables.GoLiveEvent;
import com.homeservice.api.markets.MarketSetupTables.MarketContext;
import com.homeservice.api.markets.MarketSetupTables.MarketEvent;
import com.homeservice.api.markets.persistence.GoLiveRequestEntity;
import com.homeservice.api.markets.persistence.GoLiveRequestRepository;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Go-live of a DRAFT market (markets.yaml, GO-LIVE; Design §13.5; Plan D16): a super admin
 * requests it, and only the owner account approves or rejects it, never a request the owner account
 * made. The owner account is not a permission: identity knows it from the cell's deployment
 * configuration.
 * <p>
 * Every path takes the market row FOR UPDATE before it evaluates anything (LOCK ORDER), then the
 * request's row, then evaluates the Market Pack, then changes the statuses, then appends the status
 * history and the audit log. A refusal that is a security event (403 {@code go-live-owner-only}
 * and {@code go-live-own-request}) is audited after the refused transaction rolled back, in a
 * transaction of its own that holds no market row.
 */
@Service
public class GoLiveService {

	static final Actor GO_LIVE_SYSTEM = Actor.system("markets-go-live");

	private static final String REQUEST_OPERATION = "createAdminGoLiveRequest";

	private static final String WITHDRAW_OPERATION = "withdrawAdminGoLiveRequest";

	private static final String DECIDE_OPERATION = "decideAdminGoLiveRequest";

	private final MarketRepository markets;

	private final GoLiveRequestRepository requests;

	private final MarketPackEvaluator evaluator;

	private final MarketSetupAccess access;

	private final MarketRowLocks locks;

	private final MarketSetupIdempotency idempotency;

	private final StatusHistory history;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final TransactionTemplate transactions;

	GoLiveService(MarketRepository markets, GoLiveRequestRepository requests, MarketPackEvaluator evaluator,
			MarketSetupAccess access, MarketRowLocks locks, MarketSetupIdempotency idempotency, StatusHistory history,
			AuditLog audit, ApplicationEventPublisher events, Clock clock, TransactionTemplate transactions) {
		this.markets = markets;
		this.requests = requests;
		this.evaluator = evaluator;
		this.access = access;
		this.locks = locks;
		this.idempotency = idempotency;
		this.history = history;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
		this.transactions = transactions;
	}

	/** The owner's decision: APPROVE with the reviewed fingerprint, or REJECT with a reason. */
	public sealed interface Decision {

		long lockVersion();

		record Approve(long lockVersion, String reviewedFingerprint, @Nullable String reason) implements Decision {

		}

		record Reject(long lockVersion, String reason) implements Decision {

		}

	}

	/**
	 * A go-live request of the current market: {@code markets.view-setup} in it, or the owner
	 * account. {@code callerCanDecide} is true only for the owner account on a PENDING request it did
	 * not make.
	 */
	@Transactional(readOnly = true)
	public Readable request(UUID requestId) {
		UUID marketId = MarketScope.require();
		UUID caller = this.access.staff();
		MarketEntity market = this.markets.findById(marketId)
			.orElseThrow(() -> MarketSetupException.notFound("No market of this cell has this code."));
		boolean owner = this.access.isOwnerAccount();
		if (!owner && !this.access.holds(MarketStatus.of(market.isActive()), MarketSetupAccess.VIEW_SETUP)) {
			throw MarketSetupException.permissionDenied();
		}
		GoLiveRequestEntity request = this.requests.findById(requestId)
			.orElseThrow(() -> MarketSetupException.notFound("The market has no go-live request with this ID."));
		boolean canDecide = owner && request.getStatus() == GoLiveRequestEntity.Status.PENDING
				&& !request.getRequestedBy().equals(caller);
		return new Readable(view(request, market), canDecide);
	}

	/** A go-live request with whether the caller may decide it. */
	public record Readable(GoLiveRequestView request, boolean callerCanDecide) {

	}

	/**
	 * Requests go-live of the current market (markets.yaml createAdminGoLiveRequest), recording the
	 * Market Pack's fingerprint. The owner account is refused (403 {@code go-live-own-request}),
	 * since it could never approve its own request.
	 * @return the request's ID
	 */
	public UUID requestGoLive(@Nullable String note, IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		if (this.access.isOwnerAccount()) {
			throw refused(MarketSetupException.ownRequest(), "markets.go-live.request-refused", marketId, null, staff);
		}
		MarketSetupIdempotency.Claim claim = new MarketSetupIdempotency.Claim(staff, REQUEST_OPERATION, call.key(),
				call.requestHash());
		return this.idempotency.execute(claim, () -> inTransaction(() -> {
			MarketEntity market = this.locks.forUpdate(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			this.access.require(MarketStatus.of(market.isActive()), MarketSetupAccess.REQUEST_GO_LIVE,
					MarketSetupAccess.VIEW_SETUP);
			if (market.isActive()) {
				throw MarketSetupException.marketStateConflict("The market is already live.");
			}
			if (this.requests.findByStatus(GoLiveRequestEntity.Status.PENDING).isPresent()) {
				throw MarketSetupException.goLiveRequestPending();
			}
			MarketPackView pack = this.evaluator.evaluate(market);
			if (!pack.complete()) {
				throw MarketSetupException.marketPackIncomplete(pack.itemsNotDone());
			}
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			GoLiveRequestEntity request = this.requests
				.saveAndFlush(new GoLiveRequestEntity(staff, now, note, pack.fingerprint()));
			UUID requestId = Objects.requireNonNull(request.getId());
			this.idempotency.record(claim, requestId, marketId);
			this.history.recordTransition(StatusChange.created(MarketSetupTables.GO_LIVE_RECORD, requestId, marketId,
					GoLiveRequestEntity.Status.PENDING, "REQUEST", actor, MarketSetupService.SOURCE, null, now));
			Map<String, Object> details = details(market, request);
			this.audit.append(new AuditRecord(actor, "markets.go-live.requested", MarketSetupTables.GO_LIVE_RECORD,
					requestId.toString(), marketId, details));
			this.events.publishEvent(new GoLiveRequestStatusChanged(UuidV7.next(), marketId, requestId,
					GoLiveRequestView.Status.PENDING));
			return requestId;
		}));
	}

	/**
	 * Withdraws a PENDING request (markets.yaml withdrawAdminGoLiveRequest): by the requester or
	 * another holder of {@code markets.request-go-live} in the market (placeholder, Q15).
	 */
	public UUID withdraw(UUID requestId, long lockVersion, String reason, IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		MarketSetupIdempotency.Claim claim = new MarketSetupIdempotency.Claim(staff, WITHDRAW_OPERATION, call.key(),
				call.requestHash());
		return this.idempotency.execute(claim, () -> inTransaction(() -> {
			MarketEntity market = this.locks.forUpdate(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			this.access.require(MarketStatus.of(market.isActive()), MarketSetupAccess.REQUEST_GO_LIVE,
					MarketSetupAccess.VIEW_SETUP);
			GoLiveRequestEntity request = pendingAtVersion(requestId, lockVersion);
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			TransitionResult<GoLiveRequestEntity.Status, GoLiveEvent> result = MarketSetupTables.GO_LIVE_REQUEST
				.apply(request.getStatus(), GoLiveEvent.WITHDRAW, actor, GoLiveContext.forWithdrawal());
			request.withdrawn(staff, now, reason);
			this.requests.saveAndFlush(request);
			this.idempotency.record(claim, requestId, marketId);
			this.history.recordTransition(MarketSetupTables.GO_LIVE_RECORD, requestId, marketId, result,
					MarketSetupService.SOURCE, reason, now);
			this.audit.append(new AuditRecord(actor, "markets.go-live.withdrawn", MarketSetupTables.GO_LIVE_RECORD,
					requestId.toString(), marketId, details(market, request)));
			this.events.publishEvent(new GoLiveRequestStatusChanged(UuidV7.next(), marketId, requestId,
					GoLiveRequestView.Status.WITHDRAWN));
			return requestId;
		}));
	}

	/**
	 * The owner's decision (markets.yaml decideAdminGoLiveRequest). Only the owner account, with a
	 * recent sign-in with a second factor, on a PENDING request it did not make. An approval
	 * evaluates the Market Pack again, needs it complete and the reviewed fingerprint to be both the
	 * requested and the current one, and takes the market LIVE in the same transaction.
	 */
	public UUID decide(UUID requestId, Decision decision, IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		if (!this.access.isOwnerAccount()) {
			// Audited only for a caller who can see the market's set-up: any other staff user could
			// otherwise flood the market's audit chain, whose appends wait for each other.
			if (canViewSetup(marketId)) {
				throw refused(MarketSetupException.ownerOnly(), "markets.go-live.decision-refused", marketId, requestId,
						staff);
			}
			throw MarketSetupException.ownerOnly();
		}
		this.access.requireRecentMultiFactorSignIn();
		MarketSetupIdempotency.Claim claim = new MarketSetupIdempotency.Claim(staff, DECIDE_OPERATION, call.key(),
				call.requestHash());
		try {
			return this.idempotency.execute(claim,
					() -> inTransaction(() -> decideLocked(marketId, requestId, decision, staff, claim)));
		}
		catch (MarketSetupException ex) {
			if (ex.securityEvent()) {
				throw refused(ex, "markets.go-live.decision-refused", marketId, requestId, staff);
			}
			throw ex;
		}
	}

	private boolean canViewSetup(UUID marketId) {
		return this.markets.findById(marketId)
			.map(market -> this.access.holds(MarketStatus.of(market.isActive()), MarketSetupAccess.VIEW_SETUP))
			.orElse(false);
	}

	private UUID decideLocked(UUID marketId, UUID requestId, Decision decision, UUID staff,
			MarketSetupIdempotency.Claim claim) {
		MarketEntity market = this.locks.forUpdate(marketId);
		Optional<UUID> completed = this.idempotency.completed(claim);
		if (completed.isPresent()) {
			return completed.get();
		}
		GoLiveRequestEntity found = this.requests.findById(requestId)
			.orElseThrow(() -> MarketSetupException.notFound("The market has no go-live request with this ID."));
		boolean owner = this.access.isOwnerAccount();
		boolean notRequester = !found.getRequestedBy().equals(staff);
		if (!notRequester) {
			throw MarketSetupException.ownRequest();
		}
		GoLiveRequestEntity request = pendingAtVersion(requestId, decision.lockVersion());
		Instant now = this.clock.instant();
		Actor actor = Actor.staff(staff.toString());
		if (decision instanceof Decision.Reject reject) {
			TransitionResult<GoLiveRequestEntity.Status, GoLiveEvent> result = MarketSetupTables.GO_LIVE_REQUEST.apply(
					request.getStatus(), GoLiveEvent.REJECT, actor, new GoLiveContext(owner, notRequester, false, false));
			request.decided(GoLiveRequestEntity.Status.REJECTED, staff, now, reject.reason());
			this.requests.saveAndFlush(request);
			this.idempotency.record(claim, requestId, marketId);
			this.history.recordTransition(MarketSetupTables.GO_LIVE_RECORD, requestId, marketId, result,
					MarketSetupService.SOURCE, reject.reason(), now);
			this.audit.append(new AuditRecord(actor, "markets.go-live.rejected", MarketSetupTables.GO_LIVE_RECORD,
					requestId.toString(), marketId, details(market, request)));
			this.events.publishEvent(new GoLiveRequestStatusChanged(UuidV7.next(), marketId, requestId,
					GoLiveRequestView.Status.REJECTED));
			return requestId;
		}
		Decision.Approve approve = (Decision.Approve) decision;
		MarketPackView pack = this.evaluator.evaluate(market);
		if (!pack.complete()) {
			throw MarketSetupException.marketPackIncomplete(pack.itemsNotDone());
		}
		boolean fingerprintCurrent = approve.reviewedFingerprint().equals(request.getPackFingerprint())
				&& approve.reviewedFingerprint().equals(pack.fingerprint());
		if (!fingerprintCurrent) {
			throw MarketSetupException.goLiveRequestStale();
		}
		TransitionResult<GoLiveRequestEntity.Status, GoLiveEvent> result = MarketSetupTables.GO_LIVE_REQUEST.apply(
				request.getStatus(), GoLiveEvent.APPROVE, actor,
				new GoLiveContext(owner, notRequester, fingerprintCurrent, pack.complete()));
		TransitionResult<MarketStatus, MarketEvent> wentLive = MarketSetupTables.MARKET.apply(
				MarketStatus.of(market.isActive()), MarketEvent.GO_LIVE, GO_LIVE_SYSTEM,
				new MarketContext(pack.complete()));
		request.decided(GoLiveRequestEntity.Status.APPROVED, staff, now, approve.reason());
		this.requests.saveAndFlush(request);
		market.goLive(now);
		this.markets.saveAndFlush(market);
		this.idempotency.record(claim, requestId, marketId);
		this.history.recordTransition(MarketSetupTables.GO_LIVE_RECORD, requestId, marketId, result,
				MarketSetupService.SOURCE, approve.reason(), now);
		this.history.recordTransition(MarketSetupTables.MARKET_RECORD, marketId, marketId, wentLive,
				MarketSetupService.SOURCE, "Go-live request " + requestId + " approved", now);
		this.audit.append(new AuditRecord(actor, "markets.go-live.approved", MarketSetupTables.GO_LIVE_RECORD,
				requestId.toString(), marketId, details(market, request)));
		Map<String, Object> wentLiveDetails = new LinkedHashMap<>();
		wentLiveDetails.put("code", market.getCode());
		wentLiveDetails.put("requestId", requestId.toString());
		wentLiveDetails.put("approvedBy", staff.toString());
		wentLiveDetails.put("fingerprint", request.getPackFingerprint());
		this.audit.append(new AuditRecord(GO_LIVE_SYSTEM, "markets.market.went-live", MarketSetupTables.MARKET_RECORD,
				marketId.toString(), marketId, wentLiveDetails));
		this.events.publishEvent(new GoLiveRequestStatusChanged(UuidV7.next(), marketId, requestId,
				GoLiveRequestView.Status.APPROVED));
		this.events.publishEvent(new MarketWentLive(UuidV7.next(), marketId, market.getCode()));
		return requestId;
	}

	/** The PENDING request at the caller's lockVersion: 409 otherwise. */
	private GoLiveRequestEntity pendingAtVersion(UUID requestId, long lockVersion) {
		GoLiveRequestEntity request = this.requests.findById(requestId)
			.orElseThrow(() -> MarketSetupException.notFound("The market has no go-live request with this ID."));
		if (request.getStatus() != GoLiveRequestEntity.Status.PENDING) {
			throw MarketSetupException.goLiveRequestStateConflict();
		}
		if (request.getVersion() != lockVersion) {
			throw MarketSetupException.concurrentChange();
		}
		return request;
	}

	/**
	 * Audits a refused attempt, a security event, in a transaction of its own (the refused call's
	 * transaction, if it had one, has rolled back), and returns the refusal to throw.
	 */
	private MarketSetupException refused(MarketSetupException refusal, String action, UUID marketId,
			@Nullable UUID requestId, UUID caller) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("caller", caller.toString());
		details.put("problemType", refusal.problemType());
		if (requestId != null) {
			details.put("requestId", requestId.toString());
		}
		this.transactions.executeWithoutResult(transaction -> this.audit
			.append(new AuditRecord(Actor.staff(caller.toString()), action, requestId != null
					? MarketSetupTables.GO_LIVE_RECORD : MarketSetupTables.MARKET_RECORD,
					(requestId != null ? requestId : marketId).toString(), marketId, details)));
		return refusal;
	}

	private UUID inTransaction(Supplier<UUID> work) {
		return Objects.requireNonNull(this.transactions.execute(transaction -> work.get()));
	}

	private static Map<String, Object> details(MarketEntity market, GoLiveRequestEntity request) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("code", market.getCode());
		details.put("requestedBy", request.getRequestedBy().toString());
		if (request.getDecidedBy() != null) {
			details.put("decidedBy", request.getDecidedBy().toString());
		}
		details.put("fingerprint", request.getPackFingerprint());
		details.put("status", request.getStatus().name());
		return details;
	}

	static GoLiveRequestView view(GoLiveRequestEntity request, MarketEntity market) {
		return new GoLiveRequestView(Objects.requireNonNull(request.getId()), Objects.requireNonNull(market.getId()),
				market.getCode(), GoLiveRequestView.Status.valueOf(request.getStatus().name()), request.getVersion(),
				request.getRequestedBy(), request.getRequestedAt(), request.getNote(), request.getPackFingerprint(),
				request.getDecidedBy(), request.getDecidedAt(), request.getDecisionReason(), request.getWithdrawnBy(),
				request.getWithdrawnAt(), request.getWithdrawalReason());
	}

}
