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
 * an invoice cancels its timers.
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

	private final Clock clock;

	InvoiceService(InvoiceRepository invoices, InvoiceLineRepository lines, CreditNoteRepository creditNotes,
			PaymentAllocationRepository allocations, InvoiceNumbering numbering, AgreementService agreements,
			CurrencyDefinitions currencies, StatusHistory history, AuditLog auditLog, Timers timers,
			ApplicationEventPublisher events, BillingProperties properties, Clock clock) {
		this.invoices = invoices;
		this.lines = lines;
		this.creditNotes = creditNotes;
		this.allocations = allocations;
		this.numbering = numbering;
		this.agreements = agreements;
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
	 * @throws BillingRefusedException without lines, with lines in several currencies, or for another
	 * actor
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
		Instant issuedAt = now();
		Instant dueAt = BillingPeriods.dueAt(issuedAt, serviceStart, this.properties.paymentTerms());
		NumberSeriesEntity.TakenNumber number = this.numbering.take(DocumentSeries.INVOICE);
		invoice.issue(number, issuedAt, dueAt, dueAt.plus(this.properties.gracePeriod()));
		store(invoice, result, source, null);
		this.events.publishEvent(new InvoiceIssued(UuidV7.next(), MarketScope.require(), invoice.id(),
				invoice.getAgreementId(), invoice.getKind(), dueAt));
		return result;
	}

	// --- Credit notes and write-offs ---

	/**
	 * Issues a credit note against an issued invoice (Design §10.11): partial refunds, goodwill
	 * credits, placement gap credits and corrections. It takes {@code amount} off what the invoice
	 * owes, gets the next number of the market's credit-note series, and is audited. An unpaid
	 * invoice credited in full becomes void; one with nothing left owed after a payment becomes paid.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open questions 5 and 6):
	 * whether credit notes above a threshold need maker-checker approval (Design §9.2 names refunds
	 * above a threshold) is not decided; built without approval, for staff and the system only. A
	 * credit note on a paid invoice leaves a negative balance, money owed back to the customer; how it
	 * is paid back (the refund flow, P0.28 and later) is not built here.
	 * @param amount positive, in the invoice's currency, at most what is not yet credited
	 * @throws BillingRefusedException if the invoice is not issued (or is void or written off), the
	 * amount is in another currency or more than its uncredited total, or the actor may not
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
		if (invoice.getCredited().plus(amount).isGreaterThan(invoice.getTotal())) {
			throw new BillingRefusedException(BillingRefusedException.Reason.CREDIT_EXCEEDS_INVOICE,
					"Credit notes cannot add up to more than the invoice");
		}
		NumberSeriesEntity.TakenNumber number = this.numbering.take(DocumentSeries.CREDIT_NOTE);
		CreditNoteEntity note = this.creditNotes
			.save(new CreditNoteEntity(invoice.id(), number, reason, amount, currency, now(), actor, source));
		invoice.recordCredit(amount, currency);
		if (invoice.getStatus() != InvoiceStatus.PAID && !invoice.balance().isPositive()) {
			boolean anythingPaid = invoice.getPaid().isPositive();
			apply(invoice, anythingPaid ? InvoiceEvent.SETTLE : InvoiceEvent.CANCEL_BY_CREDIT, actor, source,
					"credit-note " + note.getNumber(), new InvoiceLifecycle.Context(true, anythingPaid));
		}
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
	 * cancels its reminder timers). Called by the payment module (P0.28) when a payment succeeds, or
	 * by finance for a bank transfer. The invoices are locked, in ID order, until the transaction
	 * ends.
	 * <p>
	 * Idempotent per payment: allocating the same payment again with the same shares returns the
	 * first allocation; with other shares it is refused.
	 * @param actor the gateway, the system or staff
	 * @throws InvoiceNotFoundException if the market has no invoice of a share
	 * @throws BillingRefusedException if an invoice does not accept payments, a share is more than
	 * its invoice still owes (overpayment, open question 7), the invoices have different payers or
	 * currencies, the payment is already allocated differently, or the actor may not
	 * @throws ArithmeticException if an amount is finer than its currency allows
	 */
	@Transactional
	public List<PaymentAllocationView> allocatePayment(PaymentToAllocate payment, Actor actor, String source) {
		if (actor.type() == ActorType.CUSTOMER || actor.type() == ActorType.PROVIDER) {
			throw new BillingRefusedException(BillingRefusedException.Reason.ACTOR_NOT_ALLOWED,
					"Payments are allocated by the gateway, the system or staff");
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
		// After the locks: a repeat that waited for the first allocation sees it now.
		List<PaymentAllocationEntity> existing = this.allocations.findByPaymentIdOrderByInvoiceId(payment.paymentId());
		if (!existing.isEmpty()) {
			return sameAllocation(existing, payment);
		}
		CurrencyDefinition currency = this.currencies.require(payment.amount().currency());
		payment.amount().requireAligned(currency);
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
		Instant now = now();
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

	private List<PaymentAllocationView> sameAllocation(List<PaymentAllocationEntity> existing,
			PaymentToAllocate payment) {
		Map<UUID, Money> asked = new HashMap<>();
		payment.shares().forEach(share -> asked.put(share.invoiceId(), share.amount()));
		Map<UUID, Money> stored = new HashMap<>();
		existing.forEach(allocation -> stored.put(allocation.getInvoiceId(), allocation.getAmount()));
		if (!asked.equals(stored) || !existing.getFirst().getPaymentAmount().equals(payment.amount())) {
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
	 * invoice status change but issuing goes through here (issuing stores its number first).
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
			if (sideEffect.equals(InvoiceLifecycle.SCHEDULE_PAYMENT_TIMERS)) {
				schedulePaymentTimers(invoice);
			}
			else if (sideEffect.equals(InvoiceLifecycle.CANCEL_PAYMENT_TIMERS)) {
				cancelPaymentTimers(invoice);
			}
			else {
				throw new IllegalStateException("Unknown side effect " + sideEffect);
			}
		}
		this.events.publishEvent(new InvoiceStatusChanged(UuidV7.next(), marketId, invoice.id(),
				invoice.getAgreementId(), result.from(), result.to(), result.event()));
	}

	/**
	 * The reminders before the due date (each offset whose time is still ahead), the due date, and
	 * the end of the grace period. Due times come from the stored invoice, so the keys are stable.
	 */
	private void schedulePaymentTimers(InvoiceEntity invoice) {
		TimerTarget target = TimerTarget.of(BillingRecords.INVOICE, invoice.id());
		Instant issuedAt = Objects.requireNonNull(invoice.getIssuedAt());
		Instant dueAt = Objects.requireNonNull(invoice.getDueAt());
		int reminder = 1;
		for (Duration offset : this.properties.reminderOffsets()) {
			Instant at = dueAt.minus(offset);
			if (at.isAfter(issuedAt)) {
				this.timers.schedule(TimerRequest.of(target, REMIND_ACTION, at)
					.withPayload(Map.of(REMINDER, Integer.toString(reminder)))
					.withIdempotencyKey(REMIND_ACTION + ":" + invoice.id() + ":" + reminder));
			}
			reminder++;
		}
		this.timers.schedule(
				TimerRequest.of(target, DUE_ACTION, dueAt).withIdempotencyKey(DUE_ACTION + ":" + invoice.id()));
		this.timers.schedule(TimerRequest.of(target, OVERDUE_ACTION, Objects.requireNonNull(invoice.getOverdueAt()))
			.withIdempotencyKey(OVERDUE_ACTION + ":" + invoice.id()));
	}

	private void cancelPaymentTimers(InvoiceEntity invoice) {
		TimerTarget target = TimerTarget.of(BillingRecords.INVOICE, invoice.id());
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
