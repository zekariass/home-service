package com.homeservice.api.ledger;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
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
import com.homeservice.api.ledger.persistence.EarningJdbcRepository;
import com.homeservice.api.ledger.persistence.PayoutJdbcRepository;
import com.homeservice.api.ledger.persistence.PayoutJdbcRepository.BankLine;
import com.homeservice.api.ledger.persistence.PayoutJdbcRepository.OwedTip;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.reference.ReferenceCodeFormat;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Payout batches (ledger.yaml PAYOUTS): the maker creates one, a checker approves or rejects it,
 * and on a BANK_FILE channel finance exports the bank file and uploads the bank's result. No batch
 * is exported or paid before a second approver approved it: the batch table has no other way out of
 * PENDING_APPROVAL, and the database refuses a checker who is the maker.
 * <p>
 * <b>Separation of duties</b> (Design §9.2; ledger.yaml SEPARATION OF DUTIES): the checker is never
 * the maker; the exporter is never the maker; the uploader is never the exporter. Each is checked
 * here (403) and by a CHECK on the batch row.
 * <p>
 * <b>Money.</b> An item pays {@code amount = earnings + tips}: the net of its earnings (withholding
 * was taken when they accrued) and the tips owed. Every earning moves through
 * {@link EarningTransitions} with its StatusHistory and posting ({@code earning-added-to-payout},
 * {@code earning-payout-failed}, {@code earning-paid}); a PAID item's tips are paid out of
 * TIPS_PAYABLE ({@code tip-paid-out}). A FAILED or CANCELLED item's earnings are AVAILABLE again and
 * its tips owed again, so the next batch pays them.
 * <p>
 * <b>Lock order</b> (the ledger's order, EarningsService, with the batch first): (K) the
 * Idempotency-Key row (create); (B) the batch row, inserted (create) or locked FOR UPDATE (decide,
 * cancel, export, upload); its items and their link rows change only under it; (L1) the earnings,
 * FOR UPDATE in ascending ID order; the item and link rows (a tip share or earning another item
 * took is refused by a unique index: 409); (L3) the ledger accounts and transactions (postings);
 * then StatusHistory, and the AuditLog last.
 * <p>
 * <b>Privacy.</b> The AuditLog, StatusHistory and events get IDs, codes, counts, totals and SHA-256
 * hashes only: never an account number, a name, a note or a file's content.
 * <p>
 * <b>Transfer channels.</b> A batch on a channel that is not BANK_FILE can be created and approved,
 * and then stays APPROVED: requesting its transfers is P1.F2-2 (Follow-ups).
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml Q1) THE APPROVAL THRESHOLD: every batch needs a second
 * approver. (Q2) THE PAYOUT SCHEDULE: staff create batches by hand. (Q3) MINIMUM PAYOUT:
 * {@link PayoutPolicy}. (Q4) PAYOUT FEES: absorbed, no item has a fee. (Q5) THE BANK FILE FORMAT:
 * {@link BankFileFormat}. (Q7) A SECOND APPROVER FOR THE BANK'S RESULT: applied on upload, with the
 * separation of duties above. (Q9) MONEY RETURNED AFTER IT WAS CONFIRMED: PAID is final.
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml MAKER-CHECKER) "the checker is not a provider paid by the
 * batch". Staff users and provider accounts have separate IDs in identity, and identity does not
 * link a staff user to a provider account, so the placeholder here only refuses a checker whose ID
 * equals a provider ID in the batch, which identity's IDs make impossible today. The real check
 * needs identity to link the two (Follow-ups).
 * <p>
 * Works in the caller's market ({@link MarketScope}).
 */
@Service
public class PayoutBatchService {

	static final String SOURCE = "admin";

	static final String CREATE_OPERATION = "ledger.create-payout-batch";

	/** ILLUSTRATIVE API limit (ledger.yaml CREATING A BATCH): at most 1,000 earnings and tip shares per item. */
	static final int PER_ITEM_LIMIT = 1000;

	static final ReferenceCodeFormat BATCH_REFERENCE = ReferenceCodeFormat.withPrefix("PB");

	static final ReferenceCodeFormat ITEM_REFERENCE = ReferenceCodeFormat.withPrefix("PO");

	/** The batch completes by itself when its last item is final. */
	static final Actor COMPLETER = Actor.system("ledger-payout-batch");

	static final String CREATE = "CREATE";

	static final String REJECTED = "payout-batch-rejected";

	static final String CANCELLED = "payout-batch-cancelled";

	static final String ITEM_FAILED = "payout-item-failed";

	/** The most problems a refused result upload lists. */
	static final int MAX_ERRORS = 20;

	private final PayoutJdbcRepository payouts;

	private final EarningJdbcRepository earnings;

	private final EarningsService earningsService;

	private final LedgerPoster poster;

	private final PayoutChannels channels;

	private final PayoutProperties properties;

	private final MarketService markets;

	private final ProviderSelfService providers;

	private final CurrencyDefinitions currencies;

	private final ReferenceCodeGenerator references;

	private final StatusHistory statusHistory;

	private final AuditLog auditLog;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	PayoutBatchService(PayoutJdbcRepository payouts, EarningJdbcRepository earnings, EarningsService earningsService,
			LedgerPoster poster, PayoutChannels channels, PayoutProperties properties, MarketService markets,
			ProviderSelfService providers, CurrencyDefinitions currencies, ReferenceCodeGenerator references,
			StatusHistory statusHistory, AuditLog auditLog, ApplicationEventPublisher events, Clock clock) {
		this.payouts = payouts;
		this.earnings = earnings;
		this.earningsService = earningsService;
		this.poster = poster;
		this.channels = channels;
		this.properties = properties;
		this.markets = markets;
		this.providers = providers;
		this.currencies = currencies;
		this.references = references;
		this.statusHistory = statusHistory;
		this.auditLog = auditLog;
		this.events = events;
		this.clock = clock;
	}

	// --- Reading ---

	/** One page of the market's batches, newest first. */
	@Transactional(readOnly = true)
	public PayoutPage<PayoutBatchView> list(Collection<PayoutBatchStatus> statuses, @Nullable String channelCode,
			@Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		EarningCursor.Position after = EarningCursor.position(cursor);
		Set<PayoutBatchStatus> wanted = statuses.isEmpty() ? EnumSet.noneOf(PayoutBatchStatus.class)
				: EnumSet.copyOf(statuses);
		List<PayoutBatchView> found = this.payouts.batchesPage(marketId, wanted, channelCode,
				(after != null) ? after.workCompletedAt() : null, (after != null) ? after.id() : null, limit + 1);
		if (found.size() <= limit) {
			return new PayoutPage<>(found, null);
		}
		List<PayoutBatchView> items = found.subList(0, limit);
		PayoutBatchView last = items.getLast();
		return new PayoutPage<>(items, EarningCursor.encode(last.createdAt() + "|" + last.id()));
	}

	/** @throws PayoutBatchNotFoundException for a batch not in the market */
	@Transactional(readOnly = true)
	public PayoutBatchView get(UUID batchId) {
		return requireBatch(MarketScope.require(), batchId);
	}

	/** One page of the batch's items, by ID. */
	@Transactional(readOnly = true)
	public PayoutPage<PayoutItemView> items(UUID batchId, Collection<PayoutItemStatus> statuses,
			@Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		UUID after = idCursor(cursor);
		requireBatch(marketId, batchId);
		List<PayoutItemView> found = this.payouts.itemsPage(marketId, batchId, itemStatuses(statuses), after,
				limit + 1);
		if (found.size() <= limit) {
			return new PayoutPage<>(found, null);
		}
		List<PayoutItemView> items = found.subList(0, limit);
		return new PayoutPage<>(items, EarningCursor.encode(items.getLast().id().toString()));
	}

	/** One page of the signed-in provider's payouts (items of approved batches), newest first. */
	@Transactional(readOnly = true)
	public PayoutPage<PayoutItemView> myPayouts(UUID accountId, Collection<PayoutItemStatus> statuses,
			@Nullable String cursor, int limit) {
		UUID marketId = MarketScope.require();
		EarningCursor.Position after = EarningCursor.position(cursor);
		Optional<UUID> providerId = providerOf(accountId);
		if (providerId.isEmpty()) {
			return new PayoutPage<>(List.of(), null);
		}
		List<PayoutItemView> found = this.payouts.providerItemsPage(marketId, providerId.get(),
				itemStatuses(statuses), (after != null) ? after.workCompletedAt() : null,
				(after != null) ? after.id() : null, limit + 1);
		if (found.size() <= limit) {
			return new PayoutPage<>(found, null);
		}
		List<PayoutItemView> items = found.subList(0, limit);
		PayoutItemView last = items.getLast();
		return new PayoutPage<>(items, EarningCursor.encode(last.createdAt() + "|" + last.id()));
	}

	// --- The maker ---

	/**
	 * Creates a batch for the channel: one item per provider whose ACTIVE method is on it and usable,
	 * with their AVAILABLE, unheld earnings of work completed by the end of {@code periodEnd} and
	 * the tips owed to them by then. Every earning taken moves to IN_PAYOUT. A retry with the same
	 * Idempotency-Key and input returns the batch the first request created.
	 * @throws PayoutInvalidInputException for a channel that is not ENABLED, a date in the future, or
	 * nothing to pay
	 * @throws PayoutIdempotencyKeyReusedException for a key used before with another input
	 * @throws OptimisticLockingFailureException if another batch took an earning or tip share first
	 */
	@Transactional
	public PayoutBatchView create(UUID staffUserId, String idempotencyKey, String channelCode, LocalDate periodEnd) {
		UUID marketId = MarketScope.require();
		Instant now = this.clock.instant();
		UUID batchId = UuidV7.next();
		// (K) A repeated key waits here for the first request, then finds the batch it created. A
		// refusal below rolls the claim back, so a corrected retry may use the key again.
		if (!this.payouts.claimKey(marketId, staffUserId, CREATE_OPERATION, idempotencyKey, batchId, now)) {
			UUID earlier = this.payouts.keyRecord(marketId, staffUserId, CREATE_OPERATION, idempotencyKey)
				.orElseThrow(() -> new IllegalStateException("An Idempotency-Key without its record"));
			PayoutBatchView batch = requireBatch(marketId, earlier);
			if (!batch.channelCode().equals(channelCode) || !batch.periodEnd().equals(periodEnd)) {
				throw new PayoutIdempotencyKeyReusedException();
			}
			return batch;
		}
		PayoutChannelView channel = this.channels.enabled(channelCode)
			.orElseThrow(() -> new PayoutInvalidInputException("/channelCode", PayoutInvalidInputException.UNKNOWN_CHANNEL));
		MarketView market = this.markets.currentMarket();
		ZoneId zone = market.timeZone();
		if (periodEnd.isAfter(LocalDate.ofInstant(now, zone))) {
			throw new PayoutInvalidInputException("/periodEnd", PayoutInvalidInputException.IN_FUTURE);
		}
		Instant before = periodEnd.plusDays(1).atStartOfDay(zone).toInstant();
		String currency = market.defaultCurrency().code();
		CurrencyDefinition definition = this.currencies.require(currency);
		Money minimum = Money.of(this.properties.policyFor(marketId).minimumPayout(), currency);

		// What the batch can take, read without locks; the earnings are locked and checked below.
		Map<UUID, UUID> methods = new TreeMap<>(this.payouts.usableMethods(marketId, channel.code(), now));
		Map<UUID, List<UUID>> earningIds = this.payouts.availableEarnings(marketId, methods.keySet(), currency, before,
				PER_ITEM_LIMIT);
		Map<UUID, List<OwedTip>> tips = this.payouts.owedTips(marketId, methods.keySet(), currency,
				definition.exponent(), before, PER_ITEM_LIMIT);

		// (B) The batch row.
		Actor actor = staff(staffUserId);
		String reference = this.references
			.next(BATCH_REFERENCE, code -> this.payouts.batchReferenceTaken(marketId, code.value()))
			.value();
		this.payouts.insertBatch(batchId, marketId, reference, channel.code(), channel.kind(), periodEnd, currency,
				staffUserId, now);

		// (L1) The earnings, in ascending ID order; another maker's batch may have taken one meanwhile.
		Map<UUID, EarningView> locked = new HashMap<>();
		for (EarningView earning : this.earnings.lockAll(marketId,
				earningIds.values().stream().flatMap(List::stream).toList())) {
			if (earning.status() != EarningStatus.AVAILABLE || earning.held() || !earning.currency().equals(currency)) {
				throw new OptimisticLockingFailureException("Earning " + earning.id() + " changed concurrently");
			}
			locked.put(earning.id(), earning);
		}

		this.statusHistory.recordTransition(StatusChange.created(PayoutBatchTransitions.RECORD_TYPE, batchId, marketId,
				PayoutBatchStatus.PENDING_APPROVAL, CREATE, actor, SOURCE, null, now));
		int itemCount = 0;
		Money total = Money.zero(currency);
		for (UUID providerId : methods.keySet()) {
			List<EarningView> theirs = earningIds.getOrDefault(providerId, List.of())
				.stream()
				.map(locked::get)
				.sorted(Comparator.comparing(EarningView::id))
				.toList();
			List<OwedTip> theirTips = tips.getOrDefault(providerId, List.of())
				.stream()
				.sorted(Comparator.comparing(OwedTip::transactionId))
				.toList();
			Money net = theirs.stream().map(EarningView::net).reduce(Money.zero(currency), Money::plus)
				.requireAligned(definition);
			Money tipped = theirTips.stream().map(OwedTip::amount).reduce(Money.zero(currency), Money::plus)
				.requireAligned(definition);
			Money amount = net.plus(tipped);
			if (!amount.isPositive() || amount.isLessThan(minimum)) {
				continue;
			}
			UUID itemId = UuidV7.next();
			String itemReference = this.references
				.next(ITEM_REFERENCE, code -> this.payouts.batchReferenceTaken(marketId, code.value()))
				.value();
			this.payouts.insertItem(itemId, marketId, batchId, itemReference, providerId, methods.get(providerId), net,
					tipped, now);
			for (EarningView earning : theirs) {
				this.payouts.insertItemEarning(itemId, earning.id(), marketId, earning.net());
			}
			for (OwedTip tip : theirTips) {
				this.payouts.insertItemTip(itemId, tip, marketId);
			}
			this.statusHistory.recordTransition(StatusChange.created(PayoutItemTransitions.RECORD_TYPE, itemId,
					marketId, PayoutItemStatus.PENDING, CREATE, actor, SOURCE, null, now));
			for (EarningView earning : theirs) {
				this.earningsService.transition(marketId, earning, EarningEvent.ADD_TO_PAYOUT, actor, SOURCE,
						"payout-item:" + itemId, Map.of());
			}
			this.events.publishEvent(
					new PayoutItemStatusChanged(UuidV7.next(), marketId, itemId, batchId, providerId, null,
							PayoutItemStatus.PENDING));
			itemCount++;
			total = total.plus(amount);
		}
		if (itemCount == 0) {
			// Rolls back the batch row and the key claim.
			throw new PayoutInvalidInputException("/periodEnd", PayoutInvalidInputException.NOTHING_TO_PAY);
		}
		PayoutBatchView batch = requireBatch(marketId, batchId);
		this.auditLog.append(audit(actor, batch, "created"));
		this.events.publishEvent(
				new PayoutBatchStatusChanged(UuidV7.next(), marketId, batchId, null, PayoutBatchStatus.PENDING_APPROVAL));
		return batch;
	}

	// --- The checker ---

	/**
	 * The checker's decision. REJECT (with a note) cancels every item, so their earnings are
	 * AVAILABLE again.
	 * @throws PayoutNotPermittedException for the batch's maker (or a provider paid by it)
	 * @throws PayoutStateConflictException for a batch not PENDING_APPROVAL
	 * @throws PayoutInvalidInputException {@code /note note_required} for a rejection without a note
	 */
	@Transactional
	public PayoutBatchView decide(UUID batchId, long lockVersion, boolean approve, @Nullable String note,
			UUID staffUserId) {
		UUID marketId = MarketScope.require();
		PayoutBatchView batch = lock(marketId, batchId, lockVersion);
		if (batch.status() != PayoutBatchStatus.PENDING_APPROVAL) {
			throw new PayoutStateConflictException("The batch is not waiting for approval");
		}
		if (batch.createdBy().equals(staffUserId)) {
			throw new PayoutNotPermittedException("The maker of a payout batch cannot decide it");
		}
		List<PayoutItemView> items = this.payouts.itemsOfBatch(marketId, batchId);
		// OPEN-QUESTION placeholder (class javadoc): a checker who is a provider paid by the batch.
		if (items.stream().anyMatch(item -> item.providerId().equals(staffUserId))) {
			throw new PayoutNotPermittedException("A provider paid by a payout batch cannot decide it");
		}
		String decisionNote = blankToNull(note);
		if (!approve && decisionNote == null) {
			throw new PayoutInvalidInputException("/note", PayoutInvalidInputException.NOTE_REQUIRED);
		}
		Actor actor = staff(staffUserId);
		Instant now = this.clock.instant();
		TransitionResult<PayoutBatchStatus, PayoutBatchEvent> decided = applyBatch(batch,
				approve ? PayoutBatchEvent.APPROVE : PayoutBatchEvent.REJECT, actor, decisionNote, false);
		if (!this.payouts.decideBatch(marketId, batchId, batch.version(), decided.to(), staffUserId, decisionNote,
				now)) {
			throw new OptimisticLockingFailureException("Payout batch " + batchId + " changed concurrently");
		}
		if (!approve) {
			cancelItems(marketId, items, actor, REJECTED, now);
		}
		this.statusHistory.recordTransition(PayoutBatchTransitions.RECORD_TYPE, batchId, marketId, decided, SOURCE,
				null, now);
		PayoutBatchView after = requireBatch(marketId, batchId);
		this.auditLog.append(audit(actor, after, approve ? "approved" : "rejected", "makerId",
				batch.createdBy().toString()));
		this.events.publishEvent(
				new PayoutBatchStatusChanged(UuidV7.next(), marketId, batchId, decided.from(), decided.to()));
		// A batch on a transfer channel stays APPROVED: requesting its transfers is P1.F2-2 (Follow-ups).
		return after;
	}

	/**
	 * Cancels an APPROVED BANK_FILE batch whose file was never exported: every item CANCELLED, their
	 * earnings AVAILABLE again.
	 * @throws PayoutStateConflictException for any other batch
	 * @throws PayoutInvalidInputException {@code /note note_required} without a note
	 */
	@Transactional
	public PayoutBatchView cancel(UUID batchId, long lockVersion, @Nullable String note, UUID staffUserId) {
		UUID marketId = MarketScope.require();
		PayoutBatchView batch = lock(marketId, batchId, lockVersion);
		if (batch.status() != PayoutBatchStatus.APPROVED || batch.channelKind() != PayoutsSettings.Kind.BANK_FILE
				|| batch.exportedBy() != null) {
			throw new PayoutStateConflictException("Only an approved bank-file batch never exported can be cancelled");
		}
		String cancellationNote = blankToNull(note);
		if (cancellationNote == null) {
			throw new PayoutInvalidInputException("/note", PayoutInvalidInputException.NOTE_REQUIRED);
		}
		Actor actor = staff(staffUserId);
		Instant now = this.clock.instant();
		TransitionResult<PayoutBatchStatus, PayoutBatchEvent> cancelled = applyBatch(batch, PayoutBatchEvent.CANCEL,
				actor, cancellationNote, false);
		if (!this.payouts.cancelBatch(marketId, batchId, batch.version(), staffUserId, cancellationNote, now)) {
			throw new OptimisticLockingFailureException("Payout batch " + batchId + " changed concurrently");
		}
		cancelItems(marketId, this.payouts.itemsOfBatch(marketId, batchId), actor, CANCELLED, now);
		this.statusHistory.recordTransition(PayoutBatchTransitions.RECORD_TYPE, batchId, marketId, cancelled, SOURCE,
				null, now);
		PayoutBatchView after = requireBatch(marketId, batchId);
		this.auditLog.append(audit(actor, after, "cancelled"));
		this.events.publishEvent(
				new PayoutBatchStatusChanged(UuidV7.next(), marketId, batchId, cancelled.from(), cancelled.to()));
		return after;
	}

	// --- The bank file ---

	/**
	 * The bank file of an APPROVED or PROCESSING BANK_FILE batch. The first export starts the batch
	 * and makes every item SENT; a re-export, only by the first exporter and only while every item
	 * is still SENT, returns the same file and changes nothing. Every export is audited with the
	 * file's SHA-256.
	 * @throws PayoutNotPermittedException for the batch's maker, or a re-export by anyone but the
	 * first exporter
	 * @throws PayoutStateConflictException for a batch not on a BANK_FILE channel, not approved, or
	 * with a result applied
	 */
	@Transactional
	public BankFile export(UUID batchId, long lockVersion, UUID staffUserId) {
		UUID marketId = MarketScope.require();
		PayoutBatchView batch = lock(marketId, batchId, lockVersion);
		if (batch.channelKind() != PayoutsSettings.Kind.BANK_FILE) {
			throw new PayoutStateConflictException("The batch's channel does not pay by bank file");
		}
		if (batch.createdBy().equals(staffUserId)) {
			throw new PayoutNotPermittedException("The maker of a payout batch cannot export it");
		}
		Actor actor = staff(staffUserId);
		Instant now = this.clock.instant();
		boolean first;
		switch (batch.status()) {
			case APPROVED -> {
				first = true;
				TransitionResult<PayoutBatchStatus, PayoutBatchEvent> started = applyBatch(batch,
						PayoutBatchEvent.START, actor, null, false);
				if (!this.payouts.startBatchByExport(marketId, batchId, batch.version(), staffUserId, now)) {
					throw new OptimisticLockingFailureException("Payout batch " + batchId + " changed concurrently");
				}
				for (PayoutItemView item : this.payouts.itemsOfBatch(marketId, batchId)) {
					moveItem(marketId, item, PayoutItemEvent.SEND, actor, null, null, now);
				}
				this.statusHistory.recordTransition(PayoutBatchTransitions.RECORD_TYPE, batchId, marketId, started,
						SOURCE, null, now);
				this.events.publishEvent(new PayoutBatchStatusChanged(UuidV7.next(), marketId, batchId,
						started.from(), started.to()));
			}
			case PROCESSING -> {
				first = false;
				if (!staffUserId.equals(batch.exportedBy())) {
					throw new PayoutNotPermittedException("Only the first exporter can export a bank file again");
				}
				if (this.payouts.itemsOfBatch(marketId, batchId)
					.stream()
					.anyMatch(item -> item.status() != PayoutItemStatus.SENT)) {
					throw new PayoutStateConflictException("A result has been applied to the batch");
				}
			}
			default -> throw new PayoutStateConflictException("The batch is not approved");
		}
		CurrencyDefinition definition = this.currencies.require(batch.currency());
		List<BankFileFormat.Line> lines = new ArrayList<>();
		for (BankLine line : this.payouts.bankFileLines(marketId, batchId)) {
			lines.add(new BankFileFormat.Line(line.reference(), line.accountName(), line.accountNumber(),
					line.institutionCode(), line.amount().toCurrencyPrecision(definition).amount().toPlainString(),
					line.amount().currency()));
		}
		String content = BankFileFormat.write(batch.reference(), lines);
		String sha256 = BankFileFormat.sha256(content);
		PayoutBatchView after = requireBatch(marketId, batchId);
		if (first) {
			this.auditLog.append(audit(actor, after, "started"));
		}
		this.auditLog.append(audit(actor, after, "exported", "sha256", sha256, "lineCount", lines.size(), "format",
				BankFileFormat.ILLUSTRATIVE_CSV, "reexport", !first));
		return new BankFile(batch.reference() + ".csv", content, sha256, after);
	}

	/**
	 * Applies the bank's result to a PROCESSING BANK_FILE batch, as a whole or not at all: PAID items
	 * pay their earnings and tips out, FAILED items return their earnings to AVAILABLE and their tips
	 * to owed. A line for an item already final with the same outcome is skipped. The batch
	 * completes when its last item is final.
	 * @throws PayoutNotPermittedException for the batch's exporter
	 * @throws PayoutStateConflictException for a batch not on a BANK_FILE channel or not PROCESSING
	 * @throws PayoutInvalidInputException at {@code /content} for a file not in the result format or
	 * a line that cannot be applied
	 */
	@Transactional
	public PayoutBatchView uploadResults(UUID batchId, long lockVersion, String content, UUID staffUserId) {
		UUID marketId = MarketScope.require();
		PayoutBatchView batch = lock(marketId, batchId, lockVersion);
		if (batch.channelKind() != PayoutsSettings.Kind.BANK_FILE || batch.status() != PayoutBatchStatus.PROCESSING) {
			throw new PayoutStateConflictException("The batch is not waiting for a bank result");
		}
		if (staffUserId.equals(batch.exportedBy())) {
			throw new PayoutNotPermittedException("The exporter of a bank file cannot upload its result");
		}
		List<BankFileFormat.Result> results = BankFileFormat.parseResults(content);
		List<PayoutItemView> items = this.payouts.itemsOfBatch(marketId, batchId);
		Map<String, PayoutItemView> byReference = new HashMap<>();
		items.forEach(item -> byReference.put(item.reference(), item));
		List<PayoutInvalidInputException.Error> errors = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		Map<UUID, BankFileFormat.Result> toApply = new TreeMap<>();
		for (BankFileFormat.Result result : results) {
			PayoutItemView item = byReference.get(result.reference());
			String problem;
			if (item == null) {
				problem = PayoutInvalidInputException.UNKNOWN_ITEM;
			}
			else if (!seen.add(result.reference())) {
				problem = PayoutInvalidInputException.DUPLICATE_ITEM;
			}
			else if (item.status() == PayoutItemStatus.PENDING) {
				problem = PayoutInvalidInputException.ITEM_NOT_SENT;
			}
			else if (item.status() == PayoutItemStatus.SENT) {
				toApply.put(item.id(), result);
				continue;
			}
			else if (item.status() == result.outcome()) {
				continue;
			}
			else {
				problem = PayoutInvalidInputException.OUTCOME_CONFLICT;
			}
			if (errors.size() < MAX_ERRORS) {
				errors.add(new PayoutInvalidInputException.Error("/content", problem));
			}
		}
		if (!errors.isEmpty()) {
			throw new PayoutInvalidInputException(errors);
		}
		Actor actor = staff(staffUserId);
		Instant now = this.clock.instant();
		Map<UUID, PayoutItemView> itemsById = new HashMap<>();
		items.forEach(item -> itemsById.put(item.id(), item));
		// (L1) The earnings of the items the file settles, in ascending ID order.
		Map<UUID, EarningView> locked = lockEarnings(marketId,
				toApply.keySet().stream().map(itemsById::get).toList());
		int paid = 0;
		int failed = 0;
		for (Map.Entry<UUID, BankFileFormat.Result> entry : toApply.entrySet()) {
			PayoutItemView item = itemsById.get(entry.getKey());
			BankFileFormat.Result result = entry.getValue();
			if (result.outcome() == PayoutItemStatus.PAID) {
				moveItem(marketId, item, PayoutItemEvent.CONFIRM_PAID, actor, result.bankReference(), null, now);
				for (UUID earningId : item.earningIds()) {
					this.earningsService.transition(marketId, locked.get(earningId), EarningEvent.CONFIRM_PAID, actor,
							SOURCE, "payout-item:" + item.id(), Map.of());
				}
				if (item.tips().isPositive()) {
					this.poster.post(PostingRules.tipPaidOut(item.id(), item.providerId(), item.tips()), actor,
							"payout-item:" + item.id());
				}
				paid++;
			}
			else {
				moveItem(marketId, item, PayoutItemEvent.FAIL, actor, result.bankReference(), result.failureCode(), now);
				returnEarnings(marketId, item, locked, actor, ITEM_FAILED);
				failed++;
			}
		}
		long open = items.stream()
			.filter(item -> !toApply.containsKey(item.id()))
			.filter(item -> item.status() == PayoutItemStatus.PENDING || item.status() == PayoutItemStatus.SENT)
			.count();
		TransitionResult<PayoutBatchStatus, PayoutBatchEvent> completed = (open == 0)
				? applyBatch(batch, PayoutBatchEvent.COMPLETE, COMPLETER, null, true) : null;
		if (!this.payouts.recordResults(marketId, batchId, batch.version(), staffUserId, completed != null, now)) {
			throw new OptimisticLockingFailureException("Payout batch " + batchId + " changed concurrently");
		}
		if (completed != null) {
			this.statusHistory.recordTransition(PayoutBatchTransitions.RECORD_TYPE, batchId, marketId, completed,
					SOURCE, null, now);
		}
		PayoutBatchView after = requireBatch(marketId, batchId);
		this.auditLog.append(audit(actor, after, "results-uploaded", "sha256", BankFileFormat.sha256(content),
				"format", BankFileFormat.ILLUSTRATIVE_CSV, "lineCount", results.size(), "paidCount", paid,
				"failedCount", failed, "skippedCount", results.size() - toApply.size(), "exporterId",
				String.valueOf(batch.exportedBy())));
		if (completed != null) {
			this.events.publishEvent(
					new PayoutBatchStatusChanged(UuidV7.next(), marketId, batchId, completed.from(), completed.to()));
		}
		return after;
	}

	// --- Items and earnings ---

	/** Cancels the batch's PENDING items and returns their earnings to AVAILABLE (reject or cancel). */
	private void cancelItems(UUID marketId, List<PayoutItemView> items, Actor actor, String reason, Instant now) {
		Map<UUID, EarningView> locked = lockEarnings(marketId, items);
		for (PayoutItemView item : items) {
			moveItem(marketId, item, PayoutItemEvent.CANCEL, actor, null, null, now);
			returnEarnings(marketId, item, locked, actor, reason);
		}
	}

	/** A FAILED or CANCELLED item: its earnings AVAILABLE again (its tips are owed again once released). */
	private void returnEarnings(UUID marketId, PayoutItemView item, Map<UUID, EarningView> locked, Actor actor,
			String reason) {
		for (UUID earningId : item.earningIds()) {
			this.earningsService.transition(marketId, locked.get(earningId), EarningEvent.PAYOUT_FAILED, actor, SOURCE,
					reason, Map.of());
		}
	}

	/** (L1) Locks the items' earnings in ascending ID order. */
	private Map<UUID, EarningView> lockEarnings(UUID marketId, List<PayoutItemView> items) {
		Map<UUID, EarningView> locked = new HashMap<>();
		List<UUID> ids = items.stream().flatMap(item -> item.earningIds().stream()).toList();
		for (EarningView earning : this.earnings.lockAll(marketId, ids)) {
			if (earning.status() != EarningStatus.IN_PAYOUT) {
				throw new IllegalStateException("An earning of a payout item is not IN_PAYOUT: " + earning.id());
			}
			locked.put(earning.id(), earning);
		}
		if (locked.size() != ids.size()) {
			throw new IllegalStateException("An earning of a payout item is missing");
		}
		return locked;
	}

	/** Applies an item transition: the table, the row, its links (released when final and unpaid), history, event. */
	private void moveItem(UUID marketId, PayoutItemView item, PayoutItemEvent event, Actor actor,
			@Nullable String channelReference, @Nullable PayoutFailureCode failureCode, Instant now) {
		TransitionResult<PayoutItemStatus, PayoutItemEvent> result;
		try {
			result = PayoutItemTransitions.TABLE.apply(item.status(), event, actor,
					new PayoutItemTransitions.Context(failureCode));
		}
		catch (TransitionRejectedException ex) {
			throw new PayoutStateConflictException(ex);
		}
		if (!this.payouts.updateItemStatus(marketId, item.id(), item.status(), result.to(), channelReference,
				failureCode, now)) {
			throw new OptimisticLockingFailureException("Payout item " + item.id() + " changed concurrently");
		}
		if (result.to() == PayoutItemStatus.FAILED || result.to() == PayoutItemStatus.CANCELLED) {
			this.payouts.releaseItem(marketId, item.id(), now);
		}
		this.statusHistory.recordTransition(PayoutItemTransitions.RECORD_TYPE, item.id(), marketId, result, SOURCE,
				(failureCode != null) ? failureCode.name() : null, now);
		this.events.publishEvent(new PayoutItemStatusChanged(UuidV7.next(), marketId, item.id(), item.batchId(),
				item.providerId(), result.from(), result.to()));
	}

	private static TransitionResult<PayoutBatchStatus, PayoutBatchEvent> applyBatch(PayoutBatchView batch,
			PayoutBatchEvent event, Actor actor, @Nullable String note, boolean everyItemFinal) {
		try {
			return PayoutBatchTransitions.TABLE.apply(batch.status(), event, actor,
					new PayoutBatchTransitions.Context(note, everyItemFinal));
		}
		catch (TransitionRejectedException ex) {
			throw new PayoutStateConflictException(ex);
		}
	}

	// --- Helpers ---

	private PayoutBatchView lock(UUID marketId, UUID batchId, long lockVersion) {
		PayoutBatchView batch = this.payouts.lockBatch(marketId, batchId)
			.orElseThrow(() -> new PayoutBatchNotFoundException(batchId));
		if (batch.version() != lockVersion) {
			throw new OptimisticLockingFailureException("Payout batch " + batchId + " changed since it was read");
		}
		return batch;
	}

	private PayoutBatchView requireBatch(UUID marketId, UUID batchId) {
		return this.payouts.findBatch(marketId, batchId).orElseThrow(() -> new PayoutBatchNotFoundException(batchId));
	}

	private Optional<UUID> providerOf(UUID accountId) {
		try {
			return Optional.of(this.providers.recordOf(accountId));
		}
		catch (ProviderNotFoundException ex) {
			return Optional.empty();
		}
	}

	/**
	 * The audit entry of a batch action (ledger.yaml EVENTS AND AUDIT): IDs, codes, the item count,
	 * the total and hashes, never an account number, a name, a note or a file's content.
	 */
	private static AuditRecord audit(Actor actor, PayoutBatchView batch, String action, Object... keysAndValues) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("batchReference", batch.reference());
		details.put("status", batch.status().name());
		details.put("channelCode", batch.channelCode());
		details.put("channelKind", batch.channelKind().name());
		details.put("itemCount", batch.itemCount());
		details.put("total", batch.total().amount().toPlainString());
		details.put("currency", batch.currency());
		for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
			details.put(String.valueOf(keysAndValues[i]), String.valueOf(keysAndValues[i + 1]));
		}
		return new AuditRecord(actor, "ledger.payout-batch." + action.toLowerCase(Locale.ROOT),
				PayoutBatchTransitions.RECORD_TYPE, batch.id().toString(), MarketScope.require(), details);
	}

	private static Set<PayoutItemStatus> itemStatuses(Collection<PayoutItemStatus> statuses) {
		return statuses.isEmpty() ? EnumSet.noneOf(PayoutItemStatus.class) : EnumSet.copyOf(statuses);
	}

	/** @throws EarningInvalidCursorException for a cursor this API did not issue */
	private static @Nullable UUID idCursor(@Nullable String cursor) {
		String value = EarningCursor.decode(cursor);
		if (value == null) {
			return null;
		}
		try {
			return UUID.fromString(value);
		}
		catch (IllegalArgumentException ex) {
			throw new EarningInvalidCursorException();
		}
	}

	private static @Nullable String blankToNull(@Nullable String text) {
		return (text == null || text.isBlank()) ? null : text.strip();
	}

	private static Actor staff(UUID staffUserId) {
		return Actor.staff(staffUserId.toString());
	}

}
