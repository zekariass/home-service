package com.homeservice.api.markets;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.markets.MarketSetupTables.EvidenceContext;
import com.homeservice.api.markets.MarketSetupTables.EvidenceEvent;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.markets.persistence.PackEvidenceEntity;
import com.homeservice.api.markets.persistence.PackEvidenceRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The Market Pack of the current market (markets.yaml, MARKET PACK): its evaluation, and the
 * evidence staff record and withdraw. Evidence changes are set-up writes: each takes the market row
 * FOR SHARE first (LOCK ORDER), records its status history and is audited in its transaction.
 */
@Service
public class MarketPackService {

	private static final String WITHDRAW_OPERATION = "withdrawAdminMarketPackEvidence";

	private final MarketRepository markets;

	private final PackEvidenceRepository evidence;

	private final MarketPackEvaluator evaluator;

	private final MarketSetupAccess access;

	private final MarketRowLocks locks;

	private final MarketSetupIdempotency idempotency;

	private final StatusHistory history;

	private final AuditLog audit;

	private final Clock clock;

	private final TransactionTemplate transactions;

	MarketPackService(MarketRepository markets, PackEvidenceRepository evidence, MarketPackEvaluator evaluator,
			MarketSetupAccess access, MarketRowLocks locks, MarketSetupIdempotency idempotency, StatusHistory history,
			AuditLog audit, Clock clock, TransactionTemplate transactions) {
		this.markets = markets;
		this.evidence = evidence;
		this.evaluator = evaluator;
		this.access = access;
		this.locks = locks;
		this.idempotency = idempotency;
		this.history = history;
		this.audit = audit;
		this.clock = clock;
		this.transactions = transactions;
	}

	/**
	 * The Market Pack evaluated now. {@code markets.view-setup} in the market, or the owner account
	 * (any market of the cell, to review a go-live request).
	 */
	@Transactional(readOnly = true)
	public MarketPackView pack() {
		MarketEntity market = readable();
		return this.evaluator.evaluate(market);
	}

	/** The Market Pack's summary for a market list, if the caller may read the pack. */
	@Transactional(readOnly = true)
	public Optional<MarketPackView.Summary> summary() {
		MarketEntity market = market();
		MarketStatus status = MarketStatus.of(market.isActive());
		if (!this.access.holds(status, MarketSetupAccess.VIEW_SETUP) && !this.access.canCreateMarkets()
				&& !this.access.isOwnerAccount()) {
			return Optional.empty();
		}
		return Optional.of(this.evaluator.evaluate(market).summary());
	}

	/** One item of the Market Pack as it is now, as {@link #pack()} shows it. */
	@Transactional(readOnly = true)
	public MarketPackView.Item item(MarketPackItem item) {
		return pack().items().stream().filter(candidate -> candidate.code() == item).findFirst().orElseThrow();
	}

	/**
	 * Records the evidence of an EVIDENCE item (markets.yaml recordAdminMarketPackEvidence):
	 * RECORDED, or NOT_APPLICABLE where the item allows it. {@code lockVersion} is the current
	 * evidence's; it is needed unless the item is MISSING.
	 */
	public void recordEvidence(MarketPackItem item, MarketPackView.ItemStatus outcome, String reference,
			@Nullable String note, @Nullable Long lockVersion) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		if (outcome != MarketPackView.ItemStatus.RECORDED && outcome != MarketPackView.ItemStatus.NOT_APPLICABLE) {
			throw new IllegalArgumentException("Evidence is RECORDED or NOT_APPLICABLE");
		}
		this.transactions.executeWithoutResult(transaction -> {
			MarketEntity market = this.locks.forShare(marketId);
			this.access.require(MarketStatus.of(market.isActive()), MarketSetupAccess.RECORD_PACK_EVIDENCE,
					MarketSetupAccess.VIEW_SETUP);
			requireEvidenceItem(item);
			boolean notApplicable = outcome == MarketPackView.ItemStatus.NOT_APPLICABLE;
			if (notApplicable && !item.notApplicableAllowed()) {
				throw MarketSetupException.invalid("This item cannot be recorded as not applicable.", "/outcome",
						"not_applicable_not_allowed");
			}
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			PackEvidenceEntity record = this.evidence.findByItem(item.name()).orElse(null);
			if (record == null) {
				if (lockVersion != null) {
					throw MarketSetupException.concurrentChange();
				}
				try {
					record = this.evidence.saveAndFlush(new PackEvidenceEntity(item.name()));
				}
				catch (DataIntegrityViolationException ex) {
					// Two first recordings of the item both pass the FOR SHARE lock; UNIQUE (market_id,
					// item) refuses the second, which answers as a concurrent change (no write is kept).
					throw MarketSetupException.concurrentChange();
				}
				this.history.recordTransition(StatusChange.created(MarketSetupTables.EVIDENCE_RECORD,
						Objects.requireNonNull(record.getId()), marketId, PackEvidenceEntity.Status.MISSING, "CREATE",
						actor, MarketSetupService.SOURCE, null, now));
			}
			else if (record.getStatus() != PackEvidenceEntity.Status.MISSING || lockVersion != null) {
				requireVersion(record, lockVersion);
			}
			PackEvidenceEntity.Status from = record.getStatus();
			TransitionResult<PackEvidenceEntity.Status, EvidenceEvent> result = MarketSetupTables.PACK_EVIDENCE.apply(
					from, notApplicable ? EvidenceEvent.MARK_NOT_APPLICABLE : EvidenceEvent.RECORD, actor,
					new EvidenceContext(item.notApplicableAllowed()));
			record.record(result.to(), reference, note, staff, now);
			this.evidence.saveAndFlush(record);
			this.history.recordTransition(MarketSetupTables.EVIDENCE_RECORD, Objects.requireNonNull(record.getId()),
					marketId, result, MarketSetupService.SOURCE, null, now);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("item", item.name());
			details.put("outcome", result.to().name());
			details.put("reference", reference);
			this.audit.append(new AuditRecord(actor, "markets.pack-evidence.recorded", MarketSetupTables.EVIDENCE_RECORD,
					record.getId().toString(), marketId, details));
		});
	}

	/**
	 * Withdraws the evidence of an EVIDENCE item, back to MISSING (markets.yaml
	 * withdrawAdminMarketPackEvidence). A repeated call with the same Idempotency-Key changes nothing.
	 */
	public void withdrawEvidence(MarketPackItem item, long lockVersion, String reason, IdempotentCall call) {
		UUID marketId = MarketScope.require();
		UUID staff = this.access.staff();
		MarketSetupIdempotency.Claim claim = new MarketSetupIdempotency.Claim(staff, WITHDRAW_OPERATION, call.key(),
				call.requestHash());
		this.idempotency.execute(claim, () -> Objects.requireNonNull(this.transactions.execute(transaction -> {
			MarketEntity market = this.locks.forShare(marketId);
			Optional<UUID> completed = this.idempotency.completed(claim);
			if (completed.isPresent()) {
				return completed.get();
			}
			this.access.require(MarketStatus.of(market.isActive()), MarketSetupAccess.RECORD_PACK_EVIDENCE,
					MarketSetupAccess.VIEW_SETUP);
			requireEvidenceItem(item);
			PackEvidenceEntity record = this.evidence.findByItem(item.name())
				.filter(found -> found.getStatus() != PackEvidenceEntity.Status.MISSING)
				.orElseThrow(() -> MarketSetupException.marketStateConflict("The item has no evidence to withdraw."));
			requireVersion(record, lockVersion);
			Instant now = this.clock.instant();
			Actor actor = Actor.staff(staff.toString());
			TransitionResult<PackEvidenceEntity.Status, EvidenceEvent> result = MarketSetupTables.PACK_EVIDENCE
				.apply(record.getStatus(), EvidenceEvent.WITHDRAW, actor, new EvidenceContext(item.notApplicableAllowed()));
			String withdrawnReference = Objects.requireNonNull(record.getReference());
			record.withdraw();
			this.evidence.saveAndFlush(record);
			UUID recordId = Objects.requireNonNull(record.getId());
			this.idempotency.record(claim, recordId, marketId);
			this.history.recordTransition(MarketSetupTables.EVIDENCE_RECORD, recordId, marketId, result,
					MarketSetupService.SOURCE, reason, now);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("item", item.name());
			details.put("withdrawnOutcome", result.from().name());
			details.put("withdrawnReference", withdrawnReference);
			this.audit.append(new AuditRecord(actor, "markets.pack-evidence.withdrawn", MarketSetupTables.EVIDENCE_RECORD,
					recordId.toString(), marketId, details));
			return recordId;
		})));
	}

	private MarketEntity market() {
		UUID marketId = MarketScope.require();
		return this.markets.findById(marketId)
			.orElseThrow(() -> MarketSetupException.notFound("No market of this cell has this code."));
	}

	private MarketEntity readable() {
		this.access.staff();
		MarketEntity market = market();
		if (!this.access.holds(MarketStatus.of(market.isActive()), MarketSetupAccess.VIEW_SETUP)
				&& !this.access.isOwnerAccount()) {
			throw MarketSetupException.permissionDenied();
		}
		return market;
	}

	private static void requireEvidenceItem(MarketPackItem item) {
		if (item.kind() != MarketPackItem.Kind.EVIDENCE) {
			throw MarketSetupException.invalid("This item is checked automatically.", "", "automatic_item");
		}
	}

	private static void requireVersion(PackEvidenceEntity record, @Nullable Long lockVersion) {
		if (lockVersion == null || lockVersion != record.getVersion()) {
			throw MarketSetupException.concurrentChange();
		}
	}

}
