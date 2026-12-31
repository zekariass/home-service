package com.homeservice.api.billing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.billing.persistence.CreditNoteEntity;
import com.homeservice.api.billing.persistence.CreditNoteRepository;
import com.homeservice.api.billing.persistence.DocumentSeries;
import com.homeservice.api.billing.persistence.InvoiceEntity;
import com.homeservice.api.billing.persistence.InvoiceLineEntity;
import com.homeservice.api.billing.persistence.InvoiceLineRepository;
import com.homeservice.api.billing.persistence.InvoiceRepository;
import com.homeservice.api.billing.persistence.NumberSeriesEntity;
import com.homeservice.api.billing.persistence.PaymentAllocationEntity;
import com.homeservice.api.billing.persistence.PaymentAllocationRepository;
import com.homeservice.api.billing.persistence.PaymentReceipts;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The billing module's published API for invoices, credit notes and payment allocation (Design
 * §10.11).
 * <p>
 * <b>Invoices.</b> Period invoices come from an agreement's billing schedule
 * ({@link BillingService}). Additional charges (overtime, an extension, a late-cancellation fee,
 * damage recovery) are a draft ({@link #createDraft}) that is then issued ({@link #issue}) or
 * discarded ({@link #discard}). Issuing gives the invoice its number from the market's series
 * ({@code InvoiceNumbering}: gap-free), its due date and grace period, and schedules its reminder,
 * due and overdue timers. From then on it is never edited: corrections are credit notes.
 * <p>
 * <b>Credit notes</b> ({@link #issueCreditNote}) reduce what an issued invoice owes, with their own
 * number series, and are audited.
 * <p>
 * <b>Payments</b> are the payment module's (P0.28): {@link #allocatePayment} records how one
 * confirmed payment settles one or several invoices, once per payment.
 * <p>
 * Every status change goes through the invoice transition table ({@code InvoiceLifecycle}) with
 * its status history and an {@link InvoiceStatusChanged} event. Settling, voiding or writing off
 * an invoice cancels its timers, after the change commits ({@code InvoiceTimerCancellation}), so a
 * payment never waits for a timer that is running, nor a timer for a payment.
 * <p>
 * <b>Ledger.</b> Nothing here posts to the ledger. The ledger has no receivable account (P0.27) and
 * its revenue treatment is an open question; the payment module posts {@code payment-received}
 * when a payment succeeds (OPEN-QUESTION https://github.com/zekariass/home-service/pull/39, open
 * question 8).
 * <p>
 * <b>Market scope.</b> Every method works in the caller's {@link MarketScope} and never enters one;
 * without one it throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException}.
 */
@Service
public class InvoiceService {

	/** Timer action: a payment reminder before the due date. */
	static final String REMIND_ACTION = "billing.invoice.remind";

	/** Timer action: the due date. */
	static final String DUE_ACTION = "billing.invoice.due";

	/** Timer action: the end of the grace period. */
	static final String OVERDUE_ACTION = "billing.invoice.overdue";

	/** Timer payload key: which reminder, from 1. */
	static final String REMINDER = "reminder";

	private static final Actor TIMERS = Actor.system("billing-timers");

	private final InvoiceRepository invoices;

	private final InvoiceLineRepository lines;

	private final CreditNoteRepository creditNotes;

	private final PaymentAllocationRepository allocations;

	private final InvoiceNumbering numbering;

	private final AgreementService agreements;

	private final CurrencyDefinitions currencies;

	private final StatusHistory history;

	private final AuditLog auditLog;

	private final Timers timers;

	private final ApplicationEventPublisher events;

	private final BillingProperties properties;

	private final PaymentReceipts receipts;

	private final MarketService markets;

	private final Clock clock;

	InvoiceService(InvoiceRepository invoices, InvoiceLineRepository lines, CreditNoteRepository creditNotes,
			PaymentAllocationRepository allocations, PaymentReceipts receipts, InvoiceNumbering numbering,
			AgreementService agreements, MarketService markets, CurrencyDefinitions currencies, StatusHistory history,
			AuditLog auditLog, Timers timers, ApplicationEventPublisher events, BillingProperties properties,
			Clock clock) {
		this.invoices = invoices;
		this.lines = lines;
		this.creditNotes = creditNotes;
		this.allocations = allocations;
		this.receipts = receipts;
		this.numbering = numbering;
		this.agreements = agreements;
		this.markets = markets;
		this.currencies = currencies;
		this.history = history;
		this.auditLog = auditLog;
		this.timers = timers;
		this.events = events;
		this.properties = properties;
		this.clock = clock;
	}

	// --- Drafts and issuing ---

	/**
	 * A draft of an additional invoice on an agreement (Design §4.3: "extra invoices for things such
	 * as overtime"), with its lines. It has no number and is not owed until it is issued. An agreement
	 * that has ended can still be charged (a late-cancellation fee).
	 * @param actor staff, or the system for a module's automatic charge
	 * @throws com.homeservice.api.scheduling.agreement.AgreementNotFoundException if the market has
	 * no such agreement
	 * @throws BillingRefusedException without lines, with lines in several currencies or in another
	 * currency than the market's, or for another actor
	 * @throws ArithmeticException if an amount is finer than its currency allows
	 */
	@Transactional
	public InvoiceView createDraft(UUID agreementId, List<NewInvoiceLine> newLines, Actor actor, String source) {
		requireStaffOrSystem(actor);
		AgreementView agreement = this.agreements.get(agreementId);
		InvoiceEntity draft = draft(agreement.id(), agreement.payerCustomerId(), null, newLines, actor, source);
		return view(draft);
	}

	/**
	 * Issues a draft: its number, due date and overdue date, and its reminder timers. An additional
	 * invoice is due {@code home-service.billing.payment-terms} after it is issued.
	 * @throws InvoiceNotFoundException if the market has no such invoice
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if it is not a draft
	 * or the actor may not issue
	 * @throws InvoiceNumberingNotConfiguredException if the market has no invoice number series
	 * @throws BillingRefusedException ({@code ZERO_TOTAL}) if it charges nothing
	 */
	@Transactional
	public InvoiceView issue(UUID invoiceId, Actor actor, String source) {
		InvoiceEntity invoice = locked(invoiceId);
		issueDraft(invoice, null, actor, source);
		return view(invoice);
	}

	/**
	 * Discards a draft without issuing it: it becomes void, with no number.
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if it is not a draft
	 */
	@Transactional
	public InvoiceView discard(UUID invoiceId, Actor actor, String source, @Nullable String reason) {
		InvoiceEntity invoice = locked(invoiceId);
		apply(invoice, InvoiceEvent.DISCARD, actor, source, reason, InvoiceLifecycle.Context.NONE);
		return view(invoice);
	}

	/** Creates a draft with its lines and its first history entry. */
	InvoiceEntity draft(UUID agreementId, UUID payerCustomerId, InvoiceEntity.@Nullable SchedulePeriod period,
			List<NewInvoiceLine> newLines, Actor actor, String source) {
		if (newLines.isEmpty()) {
			throw new BillingRefusedException(BillingRefusedException.Reason.NO_LINES, "An invoice needs a line");
		}
		String currencyCode = newLines.getFirst().unitAmount().currency();
		// An agreement's invoices are in its market's currency, as its price is (BillingService),
		// so that its balance is the sum of its invoices.
		if (!currencyCode.equals(this.markets.currentMarket().defaultCurrency().code())) {
			throw new BillingRefusedException(BillingRefusedException.Reason.CURRENCY_NOT_MARKET_CURRENCY,
					"An invoice is in its market's currency");
		}
		CurrencyDefinition currency = this.currencies.require(currencyCode);
		Money total = Money.zero(currencyCode);
		for (NewInvoiceLine line : newLines) {
			if (!line.unitAmount().currency().equals(currencyCode)) {
				throw new BillingRefusedException(BillingRefusedException.Reason.CURRENCY_MISMATCH,
						"Every line of an invoice is in one currency");
			}
			total = total.plus(line.unitAmount().requireAligned(currency).multipliedBy(line.quantity()));
		}
		InvoiceEntity invoice = this.invoices.save(new InvoiceEntity(agreementId, payerCustomerId, period, total,
				currency));
		int number = 1;
		for (NewInvoiceLine line : newLines) {
			this.lines.save(new InvoiceLineEntity(invoice.id(), number++, line.item(), line.quantity(),
					line.unitAmount(), currency, line.occurrenceId(), line.priceSnapshotId()));
		}
		this.history.recordTransition(StatusChange.created(BillingRecords.INVOICE, invoice.id(), MarketScope.require(),
				invoice.getStatus(), "CREATE", actor, source, null, now()));
		return invoice;
	}

	/**
	 * Issues a draft (the table's {@code ISSUE} row): takes the next invoice number, works out the
	 * due date and the end of the grace period, and schedules the timers.
	 * @param serviceStart when the service the invoice charges starts, which it is due before; null
	 * for an additional invoice
	 */
	TransitionResult<InvoiceStatus, InvoiceEvent> issueDraft(InvoiceEntity invoice, @Nullable Instant serviceStart,
			Actor actor, String source) {
		TransitionResult<InvoiceStatus, InvoiceEvent> result = InvoiceLifecycle.TABLE.apply(invoice.getStatus(),
				InvoiceEvent.ISSUE, actor, InvoiceLifecycle.Context.NONE);
		// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 12): what an
		// invoice charging nothing (a free or fully discounted visit) becomes is not decided. It could
		// not be settled by a payment, so it is refused rather than left owed.
		if (!invoice.getTotal().isPositive()) {
			throw new BillingRefusedException(BillingRefusedException.Reason.ZERO_TOTAL,
					"An invoice charging nothing is not issued");
		}
		Instant issuedAt = now();
		Instant dueAt = BillingPeriods.dueAt(issuedAt, serviceStart, this.properties.paymentTerms());
		Instant overdueAt = dueAt.plus(this.properties.gracePeriod());
		invoice.moveTo(result.to());
		UUID marketId = MarketScope.require();
		this.history.recordTransition(BillingRecords.INVOICE, invoice.id(), marketId, result, source, null, issuedAt);
		schedulePaymentTimers(invoice.id(), issuedAt, dueAt, overdueAt);
		this.events.publishEvent(new InvoiceStatusChanged(UuidV7.next(), marketId, invoice.id(),
				invoice.getAgreementId(), result.from(), result.to(), result.event()));
		this.events.publishEvent(new InvoiceIssued(UuidV7.next(), marketId, invoice.id(), invoice.getAgreementId(),
				invoice.getKind(), dueAt));
		// The number last: the market's series stays locked from here until the transaction ends.
		invoice.issue(this.numbering.take(DocumentSeries.INVOICE), issuedAt, dueAt, overdueAt);
		return result;
	}

	// --- Credit notes and write-offs ---

	/**
	 * Issues a credit note against an issued invoice (Design §10.11): partial refunds, goodwill
	 * credits, placement gap credits and corrections. It takes {@code amount} off what the invoice
	 * owes, gets the next number of the market's credit-note series, and is audited. An unpaid
	 * invoice credited in full becomes void; one with nothing left owed after a payment becomes paid.
	 * A credit note reduces only what is still owed: it is at most the invoice's balance, so paid and
	 * credited never add up to more than the total.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open questions 5 and 6):
	 * credit notes here never touch money already paid, so they refund nothing; whether they still
	 * need maker-checker approval above a threshold is not decided (built: staff and the system,
	 * audited, without approval). Crediting or refunding money already paid (a partial refund of a
	 * paid invoice, Design §10.7, §10.11) waits for the refund flow with maker-checker approval above
	 * a threshold (Design §9.2; P1.D4) and is refused here.
	 * @param amount positive, in the invoice's currency, at most what the invoice still owes
	 * @throws BillingRefusedException if the invoice owes nothing or is not issued (a draft, paid,
	 * void or written off), the amount is in another currency or more than the invoice still owes,
	 * or the actor may not
	 * @throws IllegalArgumentException if the amount is not positive
	 * @throws ArithmeticException if the amount is finer than its currency allows
	 */
	@Transactional
	public CreditNoteView issueCreditNote(UUID invoiceId, CreditNoteReason reason, Money amount, Actor actor,
			String source) {
		Objects.requireNonNull(reason, "reason");
		requireStaffOrSystem(actor);
		InvoiceEntity invoice = locked(invoiceId);
		if (!invoice.getStatus().acceptsCreditNote()) {
			throw new BillingRefusedException(BillingRefusedException.Reason.CREDIT_NOTE_NOT_ACCEPTED,
					"An invoice " + invoice.getStatus() + " takes no credit note");
		}
		CurrencyDefinition currency = sameCurrency(invoice, amount);
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("A credit note's amount must be positive");
		}
		amount.requireAligned(currency);
		if (amount.isGreaterThan(invoice.balance())) {
			throw new BillingRefusedException(BillingRefusedException.Reason.CREDIT_EXCEEDS_INVOICE,
					"A credit note is at most what the invoice still owes");
		}
		invoice.recordCredit(amount, currency);
		if (!invoice.balance().isPositive()) {
			boolean anythingPaid = invoice.getPaid().isPositive();
			apply(invoice, anythingPaid ? InvoiceEvent.SETTLE : InvoiceEvent.CANCEL_BY_CREDIT, actor, source,
					"credit note " + reason.name(), new InvoiceLifecycle.Context(true, anythingPaid));
		}
		// The number last: the market's credit-note series stays locked until the transaction ends.
		NumberSeriesEntity.TakenNumber number = this.numbering.take(DocumentSeries.CREDIT_NOTE);
		CreditNoteEntity note = this.creditNotes
			.save(new CreditNoteEntity(invoice.id(), number, reason, amount, currency, now(), actor, source));
		UUID marketId = MarketScope.require();
		this.auditLog.append(new AuditRecord(actor, "billing.credit-note.issued", BillingRecords.CREDIT_NOTE,
				note.id().toString(), marketId, auditDetails(invoice, Map.of("creditNoteNumber", note.getNumber(),
						"reason", reason.name(), "amount", amount.amount().toPlainString()))));
		this.events.publishEvent(new CreditNoteIssued(UuidV7.next(), marketId, note.id(), invoice.id(), reason));
		return BillingViews.creditNote(note);
	}

	/**
	 * Writes off an overdue invoice as uncollectable. Staff only, audited.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 9): whether a
	 * write-off needs maker-checker approval, and what happens to a payment that arrives later.
	 * @param reason why, kept in the history (never personal data)
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if it is not
	 * overdue, or the actor is not staff
	 */
	@Transactional
	public InvoiceView writeOff(UUID invoiceId, Actor actor, String source, String reason) {
		InvoiceEntity invoice = locked(invoiceId);
		Money balance = invoice.balance();
		apply(invoice, InvoiceEvent.WRITE_OFF, actor, source, reason, InvoiceLifecycle.Context.NONE);
		this.auditLog.append(new AuditRecord(actor, "billing.invoice.written-off", BillingRecords.INVOICE,
				invoice.id().toString(), MarketScope.require(),
				auditDetails(invoice, Map.of("balance", balance.amount().toPlainString()))));
		return view(invoice);
	}

	// --- Payments ---

	/**
	 * Allocates one confirmed payment across one or several invoices of one payer (Design §10.11),
	 * share by share. Each invoice becomes partly paid, or paid when nothing is left owed (which
	 * cancels its reminder timers). Called by the payment module (P0.28) when a payment succeeds.
	 * <p>
	 * <b>Once per payment.</b> The payment's receipt is stored first, unique per market and payment
	 * ({@code payment_receipts}). Allocating the same payment again, even concurrently, waits for the
	 * first allocation to end; then the same payment with the same shares returns the first
	 * allocation, and with other shares or another amount it is refused. Then the invoices are locked,
	 * in ID order, until the transaction ends.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 13): staff
	 * recording a payment by hand (a bank transfer) is a manual payment-status change, which needs an
	 * audit entry and maker-checker approval (Design §9.2); the threshold is not decided. Until that
	 * flow exists, staff are refused: only the gateway and the system allocate.
	 * @param actor the gateway or the system
	 * @throws InvoiceNotFoundException if the market has no invoice of a share
	 * @throws BillingRefusedException if an invoice does not accept payments, a share is more than
	 * its invoice still owes (overpayment, open question 7), the invoices have different payers or
	 * currencies, the payment is already allocated differently, or the actor is not the gateway or
	 * the system
	 * @throws ArithmeticException if an amount is finer than its currency allows
	 */
	@Transactional
	public List<PaymentAllocationView> allocatePayment(PaymentToAllocate payment, Actor actor, String source) {
		if (actor.type() != ActorType.GATEWAY && actor.type() != ActorType.SYSTEM) {
			throw new BillingRefusedException(BillingRefusedException.Reason.ACTOR_NOT_ALLOWED,
					"Payments are allocated by the gateway or the system");
		}
		CurrencyDefinition currency = this.currencies.require(payment.amount().currency());
		payment.amount().requireAligned(currency);
		Instant now = now();
		// The receipt first: a concurrent allocation of the same payment waits here for this one.
		if (!this.receipts.insertIfAbsent(payment.paymentId(), payment.amount(), now, actor, source)) {
			return sameAllocation(payment);
		}
		List<UUID> invoiceIds = payment.shares().stream().map(PaymentToAllocate.Share::invoiceId).toList();
		List<InvoiceEntity> lockedInvoices = this.invoices.lockAll(invoiceIds);
		Map<UUID, InvoiceEntity> byId = new HashMap<>();
		lockedInvoices.forEach(invoice -> byId.put(invoice.id(), invoice));
		for (UUID invoiceId : invoiceIds) {
			if (!byId.containsKey(invoiceId)) {
				throw new InvoiceNotFoundException(invoiceId);
			}
		}
		UUID payer = byId.get(invoiceIds.getFirst()).getPayerCustomerId();
		for (PaymentToAllocate.Share share : payment.shares()) {
			InvoiceEntity invoice = byId.get(share.invoiceId());
			if (!invoice.getStatus().acceptsPayment()) {
				throw new BillingRefusedException(BillingRefusedException.Reason.PAYMENT_NOT_ACCEPTED,
						"An invoice " + invoice.getStatus() + " takes no payment");
			}
			sameCurrency(invoice, share.amount());
			// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 7):
			// business accounts (Design §6.10) may pay invoices of several payers; built: one payer.
			if (!invoice.getPayerCustomerId().equals(payer)) {
				throw new BillingRefusedException(BillingRefusedException.Reason.DIFFERENT_PAYERS,
						"One payment pays invoices of one payer");
			}
			if (share.amount().requireAligned(currency).isGreaterThan(invoice.balance())) {
				throw new BillingRefusedException(BillingRefusedException.Reason.SHARE_EXCEEDS_BALANCE,
						"A share is more than the invoice still owes");
			}
		}
		List<PaymentAllocationView> allocated = new ArrayList<>();
		for (PaymentToAllocate.Share share : payment.shares()) {
			InvoiceEntity invoice = byId.get(share.invoiceId());
			PaymentAllocationEntity allocation = this.allocations.save(new PaymentAllocationEntity(payment.paymentId(),
					invoice.id(), share.amount(), payment.amount(), currency, now, actor, source));
			invoice.recordPayment(share.amount(), currency);
			String reason = "payment " + payment.paymentId();
			if (!invoice.balance().isPositive()) {
				apply(invoice, InvoiceEvent.SETTLE, actor, source, reason, new InvoiceLifecycle.Context(true, true));
			}
			else if (invoice.getStatus() == InvoiceStatus.ISSUED || invoice.getStatus() == InvoiceStatus.DUE) {
				apply(invoice, InvoiceEvent.RECORD_PART_PAYMENT, actor, source, reason,
						new InvoiceLifecycle.Context(false, true));
			}
			allocated.add(BillingViews.allocation(allocation));
		}
		this.events.publishEvent(
				new PaymentAllocated(UuidV7.next(), MarketScope.require(), payment.paymentId(), invoiceIds));
		return allocated;
	}

	/** The payment was received before: its allocation if it is the same, refused otherwise. */
	private List<PaymentAllocationView> sameAllocation(PaymentToAllocate payment) {
		PaymentReceipts.Receipt receipt = this.receipts.find(payment.paymentId())
			.orElseThrow(() -> new IllegalStateException("Payment " + payment.paymentId() + " has no receipt"));
		List<PaymentAllocationEntity> existing = this.allocations.findByPaymentIdOrderByInvoiceId(payment.paymentId());
		Map<UUID, Money> asked = new HashMap<>();
		payment.shares().forEach(share -> asked.put(share.invoiceId(), share.amount()));
		Map<UUID, Money> stored = new HashMap<>();
		existing.forEach(allocation -> stored.put(allocation.getInvoiceId(), allocation.getAmount()));
		if (!asked.equals(stored) || !receipt.amount().equals(payment.amount())) {
			throw new BillingRefusedException(BillingRefusedException.Reason.PAYMENT_ALREADY_ALLOCATED,
					"Payment " + payment.paymentId() + " is already allocated differently");
		}
		return existing.stream().map(BillingViews::allocation).toList();
	}

	// --- Reads ---

	/**
	 * An invoice with its lines.
	 * @throws InvoiceNotFoundException if the current market has none with this ID
	 */
	@Transactional(readOnly = true)
	public InvoiceView get(UUID invoiceId) {
		return view(entity(invoiceId));
	}

	/**
	 * An invoice with its lines, its credit notes and its payments, read together, so its amounts
	 * and lists agree.
	 * @throws InvoiceNotFoundException if the current market has none with this ID
	 */
	@Transactional(readOnly = true)
	public InvoiceDocument document(UUID invoiceId) {
		InvoiceEntity invoice = entity(invoiceId);
		return new InvoiceDocument(view(invoice),
				this.creditNotes.findByInvoiceIdOrderByNumberSequence(invoiceId)
					.stream()
					.map(BillingViews::creditNote)
					.toList(),
				this.allocations.findByInvoiceIdOrderByAllocatedAtAscIdAsc(invoiceId)
					.stream()
					.map(BillingViews::allocation)
					.toList());
	}

	/**
	 * The agreements of the payer's invoices in the current market with a payment allocated to them
	 * (paid or partly paid), whatever the agreement: business accounts' agreements included, and
	 * credit notes not counted. Payments are allocated by the gateway or the system only
	 * ({@link #allocatePayment}). For the promotions module's "first booking" rule.
	 * <p>
	 * OPEN-QUESTION (P1.Q0-C, Q4; https://github.com/zekariass/home-service/pull/98): what counts as
	 * a first booking is not decided. Placeholder, as promotions.yaml: the payer has no invoice in
	 * the market that a payment has paid or partly paid.
	 */
	@Transactional(readOnly = true)
	public Set<UUID> agreementIdsPaidBy(UUID payerCustomerId) {
		MarketScope.require();
		return Set.copyOf(this.invoices.findAgreementIdsWithPaymentsByPayer(payerCustomerId));
	}

	/** An agreement's invoices with their lines, oldest first. */
	@Transactional(readOnly = true)
	public List<InvoiceView> findByAgreement(UUID agreementId) {
		MarketScope.require();
		List<InvoiceEntity> found = this.invoices.findByAgreementIdOrderByCreatedAtAscIdAsc(agreementId);
		if (found.isEmpty()) {
			return List.of();
		}
		Map<UUID, List<InvoiceLineEntity>> linesByInvoice = new LinkedHashMap<>();
		this.lines.findByInvoiceIdInOrderByInvoiceIdAscLineNumberAsc(found.stream().map(InvoiceEntity::id).toList())
			.forEach(line -> linesByInvoice.computeIfAbsent(line.getInvoiceId(), id -> new ArrayList<>()).add(line));
		return found.stream()
			.map(invoice -> BillingViews.invoice(invoice, linesByInvoice.getOrDefault(invoice.id(), List.of())))
			.toList();
	}

	/** The credit notes against an invoice, in number order. */
	@Transactional(readOnly = true)
	public List<CreditNoteView> creditNotes(UUID invoiceId) {
		entity(invoiceId);
		return this.creditNotes.findByInvoiceIdOrderByNumberSequence(invoiceId)
			.stream()
			.map(BillingViews::creditNote)
			.toList();
	}

	/** The payments allocated to an invoice, oldest first. */
	@Transactional(readOnly = true)
	public List<PaymentAllocationView> allocations(UUID invoiceId) {
		entity(invoiceId);
		return this.allocations.findByInvoiceIdOrderByAllocatedAtAscIdAsc(invoiceId)
			.stream()
			.map(BillingViews::allocation)
			.toList();
	}

	/** An invoice's status history, from its creation. */
	@Transactional(readOnly = true)
	public List<StatusHistoryEntry> history(UUID invoiceId) {
		entity(invoiceId);
		return this.history.timeline(MarketScope.require(), BillingRecords.INVOICE, invoiceId);
	}

	// --- Timers ---

	/**
	 * A reminder timer fired: publishes {@link InvoicePaymentReminderDue} if something is still owed
	 * and the invoice is not due yet. A settled or voided invoice's timers are cancelled, so this
	 * re-check covers only a race with that.
	 */
	@Transactional
	void remind(UUID invoiceId, int reminder) {
		this.invoices.findById(invoiceId).ifPresent(invoice -> {
			boolean beforeDue = invoice.getStatus() == InvoiceStatus.ISSUED
					|| invoice.getStatus() == InvoiceStatus.PARTLY_PAID;
			if (beforeDue && invoice.balance().isPositive()) {
				this.events.publishEvent(new InvoicePaymentReminderDue(UuidV7.next(), MarketScope.require(),
						invoice.id(), invoice.getAgreementId(), reminder, Objects.requireNonNull(invoice.getDueAt())));
			}
		});
	}

	/** The due-date timer fired: an issued invoice with nothing paid becomes due. */
	@Transactional
	void becomeDue(UUID invoiceId) {
		this.invoices.lockById(invoiceId).ifPresent(invoice -> {
			if (invoice.getStatus() == InvoiceStatus.ISSUED) {
				apply(invoice, InvoiceEvent.BECOME_DUE, TIMERS, "system", null, InvoiceLifecycle.Context.NONE);
			}
		});
	}

	/** The grace-period timer fired: an invoice that still owes something becomes overdue. */
	@Transactional
	void becomeOverdue(UUID invoiceId) {
		this.invoices.lockById(invoiceId).ifPresent(invoice -> {
			InvoiceStatus status = invoice.getStatus();
			if (status == InvoiceStatus.ISSUED || status == InvoiceStatus.DUE || status == InvoiceStatus.PARTLY_PAID) {
				apply(invoice, InvoiceEvent.BECOME_OVERDUE, TIMERS, "system", null, InvoiceLifecycle.Context.NONE);
			}
		});
	}

	// --- Transitions ---

	/**
	 * Applies an event of the invoice table, with its history, side effects and event. Every
	 * invoice status change but issuing ({@link #issueDraft}) goes through here.
	 */
	TransitionResult<InvoiceStatus, InvoiceEvent> apply(InvoiceEntity invoice, InvoiceEvent event, Actor actor,
			String source, @Nullable String reason, InvoiceLifecycle.Context context) {
		TransitionResult<InvoiceStatus, InvoiceEvent> result = InvoiceLifecycle.TABLE.apply(invoice.getStatus(), event,
				actor, context);
		store(invoice, result, source, reason);
		return result;
	}

	private void store(InvoiceEntity invoice, TransitionResult<InvoiceStatus, InvoiceEvent> result, String source,
			@Nullable String reason) {
		invoice.moveTo(result.to());
		UUID marketId = MarketScope.require();
		this.history.recordTransition(BillingRecords.INVOICE, invoice.id(), marketId, result, source, reason, now());
		for (SideEffect sideEffect : result.sideEffects()) {
			// The one side effect of these rows, cancelling the payment timers, runs after commit
			// from the InvoiceStatusChanged event (InvoiceTimerCancellation): cancelling here would lock
			// the timer rows while the invoice is locked, the opposite order of a running timer
			// handler, and the two could deadlock. Scheduling them is issuing's (issueDraft).
			if (!sideEffect.equals(InvoiceLifecycle.CANCEL_PAYMENT_TIMERS)) {
				throw new IllegalStateException("Unexpected side effect " + sideEffect + " outside issuing");
			}
		}
		this.events.publishEvent(new InvoiceStatusChanged(UuidV7.next(), marketId, invoice.id(),
				invoice.getAgreementId(), result.from(), result.to(), result.event()));
	}

	/**
	 * The reminders before the due date (each offset whose time is still ahead), the due date, and
	 * the end of the grace period. Due times are the ones stored on the invoice, so the keys are
	 * stable.
	 */
	private void schedulePaymentTimers(UUID invoiceId, Instant issuedAt, Instant dueAt, Instant overdueAt) {
		TimerTarget target = TimerTarget.of(BillingRecords.INVOICE, invoiceId);
		int reminder = 1;
		for (Duration offset : this.properties.reminderOffsets()) {
			Instant at = dueAt.minus(offset);
			if (at.isAfter(issuedAt)) {
				this.timers.schedule(TimerRequest.of(target, REMIND_ACTION, at)
					.withPayload(Map.of(REMINDER, Integer.toString(reminder)))
					.withIdempotencyKey(REMIND_ACTION + ":" + invoiceId + ":" + reminder));
			}
			reminder++;
		}
		this.timers.schedule(
				TimerRequest.of(target, DUE_ACTION, dueAt).withIdempotencyKey(DUE_ACTION + ":" + invoiceId));
		this.timers.schedule(TimerRequest.of(target, OVERDUE_ACTION, overdueAt)
			.withIdempotencyKey(OVERDUE_ACTION + ":" + invoiceId));
	}

	/**
	 * Cancels an invoice's reminder, due and overdue timers: after a change that settled, voided or
	 * wrote it off has committed ({@code InvoiceTimerCancellation}). A timer that fired in between
	 * found the invoice in a status it ignores.
	 */
	@Transactional
	void cancelPaymentTimers(UUID invoiceId) {
		TimerTarget target = TimerTarget.of(BillingRecords.INVOICE, invoiceId);
		for (String action : List.of(REMIND_ACTION, DUE_ACTION, OVERDUE_ACTION)) {
			this.timers.cancel(target, action);
		}
	}

	// --- Helpers ---

	private static void requireStaffOrSystem(Actor actor) {
		if (actor.type() != ActorType.STAFF && actor.type() != ActorType.SYSTEM) {
			throw new BillingRefusedException(BillingRefusedException.Reason.ACTOR_NOT_ALLOWED,
					"Only staff and the system do this");
		}
	}

	private CurrencyDefinition sameCurrency(InvoiceEntity invoice, Money amount) {
		if (!amount.currency().equals(invoice.getTotal().currency())) {
			throw new BillingRefusedException(BillingRefusedException.Reason.CURRENCY_MISMATCH,
					"The amount is not in the invoice's currency");
		}
		return this.currencies.require(amount.currency());
	}

	private static Map<String, Object> auditDetails(InvoiceEntity invoice, Map<String, String> more) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("invoiceId", invoice.id().toString());
		details.put("invoiceNumber", Objects.requireNonNull(invoice.getNumber()));
		details.put("currency", invoice.getTotal().currency());
		details.putAll(more);
		return details;
	}

	private InvoiceEntity entity(UUID invoiceId) {
		MarketScope.require();
		return this.invoices.findById(invoiceId).orElseThrow(() -> new InvoiceNotFoundException(invoiceId));
	}

	/** The invoice, locked until the transaction ends. */
	InvoiceEntity locked(UUID invoiceId) {
		MarketScope.require();
		return this.invoices.lockById(invoiceId).orElseThrow(() -> new InvoiceNotFoundException(invoiceId));
	}

	InvoiceView view(InvoiceEntity invoice) {
		return BillingViews.invoice(invoice, this.lines.findByInvoiceIdOrderByLineNumber(invoice.id()));
	}

	private Instant now() {
		return BillingPeriods.micros(this.clock.instant());
	}

}
