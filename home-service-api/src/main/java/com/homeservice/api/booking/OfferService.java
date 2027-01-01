package com.homeservice.api.booking;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.booking.persistence.OfferEntity;
import com.homeservice.api.booking.persistence.OfferRepository;
import com.homeservice.api.booking.persistence.OfferVersionEntity;
import com.homeservice.api.booking.persistence.OfferVersionRepository;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.booking.persistence.RequestRepository;
import com.homeservice.api.booking.persistence.RequestStaffNoteEntity;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.pricing.PricingService;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.reference.ReferenceCodeFormat;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;

import tools.jackson.databind.node.ObjectNode;

/**
 * Published API: offers and their versions, from the operator's draft to the customer's decision
 * (Design §6.1, §6.2, §8.3), contract {@code contracts/openapi/modules/booking.yaml}.
 * <p>
 * Every change locks the request's row, then the offer's, so the changes of one request (and the
 * acceptance of its offer) run one after the other: acceptance creates exactly one agreement, and
 * a repeated acceptance of the same version returns it. Version statuses change only through
 * {@link OfferLifecycle} (through {@link BookingWorkflow}). Works in the caller's market scope.
 */
@Service
public class OfferService {

	static final ReferenceCodeFormat REFERENCE_FORMAT = ReferenceCodeFormat.withPrefix("OF");

	static final String SENT_ACTION = "booking.offer.sent";

	static final String WITHDRAWN_ACTION = "booking.offer.withdrawn";

	/** The conflict reason when the policies in force differ from a version's (Q-A1-2). */
	static final String POLICIES_CHANGED = "policies changed";

	/** The request statuses an offer's draft can be changed or revised in (contract, Q2). */
	static final Set<RequestStatus> DRAFTING = Set.of(RequestStatus.UNDER_REVIEW, RequestStatus.OFFERED,
			RequestStatus.EXPIRED, RequestStatus.CLARIFICATION_REQUIRED);

	/** The request statuses a version can be sent in (contract, Q2). */
	static final Set<RequestStatus> SENDING = Set.of(RequestStatus.UNDER_REVIEW, RequestStatus.OFFERED,
			RequestStatus.EXPIRED);

	private final RequestRepository requests;

	private final OfferRepository offers;

	private final OfferVersionRepository versions;

	private final OfferTerms terms;

	private final BookingWorkflow workflow;

	private final Safeguarding safeguarding;

	private final PricingService pricing;

	private final AgreementService agreements;

	private final InvoiceService invoices;

	private final MarketService markets;

	private final BookingProperties properties;

	private final AuditLog audit;

	private final ReferenceCodeGenerator references;

	private final StaffNotes staffNotes;

	private final Clock clock;

	OfferService(RequestRepository requests, OfferRepository offers, OfferVersionRepository versions, OfferTerms terms,
			BookingWorkflow workflow, Safeguarding safeguarding, PricingService pricing, AgreementService agreements,
			InvoiceService invoices, MarketService markets, BookingProperties properties, AuditLog audit,
			ReferenceCodeGenerator references, StaffNotes staffNotes, Clock clock) {
		this.requests = requests;
		this.offers = offers;
		this.versions = versions;
		this.terms = terms;
		this.workflow = workflow;
		this.safeguarding = safeguarding;
		this.pricing = pricing;
		this.agreements = agreements;
		this.invoices = invoices;
		this.markets = markets;
		this.properties = properties;
		this.audit = audit;
		this.references = references;
		this.staffNotes = staffNotes;
		this.clock = clock;
	}

	// Customer

	/**
	 * The offers of a customer's request, with only the versions sent to them.
	 * @throws RequestNotFoundException if the customer has no such request
	 */
	@Transactional(readOnly = true)
	public List<OfferView> listOwn(UUID customerId, UUID requestId) {
		RequestEntity request = this.requests.findById(requestId)
			.filter(found -> found.getCustomerId().equals(customerId))
			.orElseThrow(() -> new RequestNotFoundException(requestId));
		return this.offers.findByRequestId(request.id())
			.flatMap(offer -> customerView(offer, request))
			.map(List::of)
			.orElse(List.of());
	}

	/**
	 * An offer as its customer sees it.
	 * @throws OfferNotFoundException if the customer has no such offer, or was sent none of its
	 * versions
	 */
	@Transactional(readOnly = true)
	public OfferView getOwn(UUID customerId, UUID offerId) {
		OfferEntity offer = this.offers.findById(offerId).orElseThrow(() -> new OfferNotFoundException(offerId));
		RequestEntity request = this.requests.findById(offer.getRequestId())
			.filter(found -> found.getCustomerId().equals(customerId))
			.orElseThrow(() -> new OfferNotFoundException(offerId));
		return customerView(offer, request).orElseThrow(() -> new OfferNotFoundException(offerId));
	}

	/**
	 * Who receives the service of the request an offer answers, without their contact details: a
	 * plain read (no lock, no customer check) for the modules that hold the agreement made from the
	 * offer (fulfilment's recipient-only check-in code, fulfilment.yaml Q19). Works in the caller's
	 * market scope.
	 * @return empty if the current market has no such offer
	 */
	@Transactional(readOnly = true)
	public Optional<RequestRecipient> recipientOf(UUID offerId) {
		return this.offers.findById(offerId)
			.flatMap(offer -> this.requests.findById(offer.getRequestId()))
			.map(request -> RequestRecipient.of(request.getRecipient()));
	}

	/**
	 * Accepts a version: creates the agreement and its first invoice. Repeating it for the version
	 * accepted returns them again, with {@link OfferAcceptanceView#created()} false.
	 * @throws OfferNotFoundException if the customer has no such offer or version
	 * @throws BookingStateConflictException if the version is not the acceptable one (superseded,
	 * expired, withdrawn, rejected, past its {@code expiresAt}) or the request is not OFFERED
	 */
	@Transactional
	public OfferAcceptanceView accept(UUID customerId, UUID offerId, int offerVersion) {
		Locked locked = lockOwn(customerId, offerId);
		OfferVersionEntity version = sentVersion(locked.offer(), offerVersion);
		if (version.getStatus() == OfferStatus.ACCEPTED) {
			return acceptance(locked.offer(), version, false);
		}
		if (locked.request().getStatus() != RequestStatus.OFFERED) {
			throw new BookingStateConflictException("The request no longer has an offer to accept.",
					"request status " + locked.request().getStatus());
		}
		Instant now = this.clock.instant();
		transition(locked, version, OfferEvent.ACCEPT, Actor.customer(customerId.toString()),
				BookingRecords.CUSTOMER_SOURCE, null, accepted -> accepted.decided(now));
		this.versions.saveAndFlush(version);
		return acceptance(locked.offer(), version, true);
	}

	/** Rejects the acceptable version: the request goes back to review. */
	@Transactional
	public OfferView reject(UUID customerId, UUID offerId, int offerVersion, @Nullable String reason) {
		Locked locked = lockOwn(customerId, offerId);
		OfferVersionEntity version = sentVersion(locked.offer(), offerVersion);
		Instant now = this.clock.instant();
		// The customer's words stay on the version, which can be erased; the history only says a
		// reason was given.
		transition(locked, version, OfferEvent.REJECT, Actor.customer(customerId.toString()),
				BookingRecords.CUSTOMER_SOURCE, (reason == null) ? null : BookingRecords.CUSTOMER_REASON, rejected -> {
					rejected.decided(now);
					rejected.rejectedBecause(reason);
				});
		this.offers.saveAndFlush(locked.offer());
		return customerView(locked.offer(), locked.request()).orElseThrow();
	}

	// Staff

	/** The request's offer, if it has one, as staff see it. */
	@Transactional
	public List<OfferView> listForStaff(StaffAccess staff, UUID requestId) {
		RequestEntity request = this.requests.findById(requestId)
			.orElseThrow(() -> new RequestNotFoundException(requestId));
		return this.offers.findByRequestId(request.id()).map(offer -> List.of(staffView(offer, request, staff)))
			.orElse(List.of());
	}

	/** An offer as staff see it. Read-write: showing safeguarding answers is audited. */
	@Transactional
	public OfferView getForStaff(StaffAccess staff, UUID offerId) {
		OfferEntity offer = this.offers.findById(offerId).orElseThrow(() -> new OfferNotFoundException(offerId));
		RequestEntity request = this.requests.findById(offer.getRequestId()).orElseThrow();
		return staffView(offer, request, staff);
	}

	/**
	 * Creates the offer of a request UNDER_REVIEW, with version 1 in DRAFT and its price preview.
	 * @throws BookingStateConflictException if the request is not under review or has an offer
	 * @throws InvalidBookingInputException if the choices do not fit, or no price can be calculated
	 * @throws SafeguardingAccessDeniedException if the changes name a withheld answer
	 */
	@Transactional
	public OfferView create(StaffAccess staff, UUID requestId, OfferDraft draft) {
		RequestEntity request = this.requests.lockById(requestId)
			.orElseThrow(() -> new RequestNotFoundException(requestId));
		if (request.getStatus() != RequestStatus.UNDER_REVIEW) {
			throw new BookingStateConflictException("An offer is made for a request under review.",
					"request status " + request.getStatus());
		}
		if (this.offers.findByRequestId(requestId).isPresent()) {
			throw new BookingStateConflictException("The request has an offer already; revise it.", "offer exists");
		}
		Integer formNumber = request.getFormNumber();
		ObjectNode answers = request.getAnswers();
		if (formNumber == null || answers == null) {
			throw new BookingStateConflictException("The request has no answers.", "request incomplete");
		}
		OfferVersionEntity.Terms built = this.terms.build(request, draft, formNumber,
				corrected(staff, request.getServiceCode(), formNumber, answers, draft.answerChanges()));
		Instant now = this.clock.instant();
		String reference = this.references
			.next(REFERENCE_FORMAT, code -> this.offers.existsByReference(code.value()))
			.value();
		OfferEntity offer = this.offers.saveAndFlush(new OfferEntity(reference, requestId, staff.staffId(), now));
		OfferVersionEntity version = this.versions
			.saveAndFlush(new OfferVersionEntity(offer.id(), 1, request.getServiceCode(), staff.staffId(), built));
		this.workflow.versionCreated(version, staff.actor(), BookingRecords.STAFF_SOURCE);
		return staffView(offer, request, staff);
	}

	/** Replaces the open draft's choices and prices it again. */
	@Transactional
	public OfferView updateDraft(StaffAccess staff, UUID offerId, long lockVersion, int offerVersion,
			OfferDraft draft) {
		Locked locked = lockForStaff(offerId, lockVersion);
		requireRequestIn(locked.request(), DRAFTING);
		OfferVersionEntity version = this.versions.findByOfferIdAndNumber(offerId, offerVersion)
			.filter(found -> found.getStatus() == OfferStatus.DRAFT)
			.orElseThrow(() -> new BookingStateConflictException("Only the open draft can be changed.",
					"version not draft"));
		version.replaceTerms(this.terms.build(locked.request(), draft, version.getFormNumber(), corrected(staff,
				version.getServiceCode(), version.getFormNumber(), version.getAnswers(), draft.answerChanges())));
		locked.offer().changed(this.clock.instant());
		this.offers.saveAndFlush(locked.offer());
		return staffView(locked.offer(), locked.request(), staff);
	}

	/**
	 * Adds a DRAFT revision, a copy of a version that was sent, priced again now.
	 * @param fromVersion the version to copy, or {@code null} for the SENT one (or the last sent)
	 */
	@Transactional
	public OfferView revise(StaffAccess staff, UUID offerId, long lockVersion, @Nullable Integer fromVersion) {
		Locked locked = lockForStaff(offerId, lockVersion);
		requireRequestIn(locked.request(), DRAFTING);
		if (this.versions.findByOfferIdAndStatus(offerId, OfferStatus.DRAFT).isPresent()) {
			throw new BookingStateConflictException("The offer has an open draft already.", "draft exists");
		}
		List<OfferVersionEntity> all = this.versions.findByOfferIdOrderByNumberDesc(offerId);
		Optional<OfferVersionEntity> source;
		if (fromVersion != null) {
			source = all.stream().filter(version -> version.getNumber() == fromVersion).findFirst()
				.filter(version -> OfferLifecycle.wasSent(version.getStatus(), version.getSentAt()));
		}
		else {
			source = all.stream().filter(version -> version.getStatus() == OfferStatus.SENT).findFirst()
				.or(() -> all.stream().filter(version -> OfferLifecycle.wasSent(version.getStatus(),
						version.getSentAt())).findFirst());
		}
		OfferVersionEntity from = source.orElseThrow(
				() -> new BookingStateConflictException("Only a version that was sent can be revised.", "not sent"));
		OfferVersionEntity.Terms built = this.terms.build(locked.request(), OfferTerms.choicesOf(from),
				from.getFormNumber(), from.getAnswers());
		int number = this.versions.highestNumber(offerId) + 1;
		OfferVersionEntity revision = this.versions
			.saveAndFlush(new OfferVersionEntity(offerId, number, from.getServiceCode(), staff.staffId(), built));
		this.workflow.versionCreated(revision, staff.actor(), BookingRecords.STAFF_SOURCE);
		locked.offer().changed(this.clock.instant());
		this.offers.saveAndFlush(locked.offer());
		return staffView(locked.offer(), locked.request(), staff);
	}

	/**
	 * Sends the open draft: the SENT version before it is superseded, and its expiry starts. The
	 * version expires after the market's payment window, but at the latest when its first visit
	 * starts (less the market's minimum lead time, Q-A1-5).
	 * @throws InvalidBookingInputException if its choices no longer fit (the address, the provider
	 * arrangement, the date, the answers or the price book)
	 * @throws BookingStateConflictException if the policies in force changed since the draft was
	 * priced (reason {@code policies changed}): update the draft first
	 */
	@Transactional
	public OfferView send(StaffAccess staff, UUID offerId, long lockVersion, int offerVersion) {
		Locked locked = lockForStaff(offerId, lockVersion);
		requireRequestIn(locked.request(), SENDING);
		OfferVersionEntity version = this.versions.findByOfferIdAndNumber(offerId, offerVersion)
			.filter(found -> found.getStatus() == OfferStatus.DRAFT)
			.orElseThrow(() -> new BookingStateConflictException("Only the open draft can be sent.",
					"version not draft"));
		// The choices are checked again now (the address, the provider arrangement, the date and the
		// price), storing nothing: the version keeps the price snapshot it was priced with.
		List<PolicyRef> inForce = this.terms.recheck(locked.request(), version);
		if (!Set.copyOf(inForce).equals(Set.copyOf(version.getPolicies()))) {
			// OPEN-QUESTION (P1.A1, Q-A1-2, https://github.com/zekariass/home-service/issues/72): the
			// customer would see policies that are no longer in force, and acceptance would refuse
			// them. Placeholder: refused until staff update the draft, which takes the new ones.
			throw new BookingStateConflictException(
					"The policies changed since the draft was priced. Update the draft before sending it.",
					POLICIES_CHANGED);
		}
		Instant now = this.clock.instant();
		Instant expiresAt = expiresAt(version, now);
		transition(locked, version, OfferEvent.SEND, staff.actor(), BookingRecords.STAFF_SOURCE, null,
				sent -> sent.sent(now, expiresAt));
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("offerVersion", version.getNumber());
		details.put("priceSnapshotId", version.getPriceSnapshotId().toString());
		details.put("expiresAt", expiresAt.toString());
		this.audit.append(new AuditRecord(staff.actor(), SENT_ACTION, BookingRecords.OFFER, offerId.toString(),
				MarketScope.require(), details));
		this.offers.saveAndFlush(locked.offer());
		return staffView(locked.offer(), locked.request(), staff);
	}

	/** Withdraws the SENT version (back to review) or discards the open draft. */
	@Transactional
	public OfferView withdraw(StaffAccess staff, UUID offerId, long lockVersion, int offerVersion, String reason,
			@Nullable String messageToCustomer) {
		Locked locked = lockForStaff(offerId, lockVersion);
		if (StaffNotes.invalid(reason)) {
			throw new StaffReasonInvalidException();
		}
		OfferVersionEntity version = this.versions.findByOfferIdAndNumber(offerId, offerVersion)
			.orElseThrow(() -> new BookingStateConflictException("No such version.", "no version"));
		boolean wasSent = version.getStatus() == OfferStatus.SENT;
		Instant now = this.clock.instant();
		// The reason is kept as an erasable staff note; the history and the audit entry carry only
		// its ID.
		UUID noteId = this.staffNotes.record(locked.request().id(), RequestStaffNoteEntity.Kind.OFFER_WITHDRAWAL,
				reason, staff);
		transition(locked, version, OfferEvent.WITHDRAW, staff.actor(), BookingRecords.STAFF_SOURCE,
				BookingRecords.staffNoteReason(noteId), withdrawn -> {
					withdrawn.decided(now);
					withdrawn.withdrawnBecause(noteId, wasSent ? messageToCustomer : null);
				});
		if (wasSent) {
			this.audit.append(new AuditRecord(staff.actor(), WITHDRAWN_ACTION, BookingRecords.OFFER,
					offerId.toString(), MarketScope.require(), Map.of("offerVersion", version.getNumber(),
							"reasonRecorded", true, "staffNoteId", noteId.toString())));
		}
		this.offers.saveAndFlush(locked.offer());
		return staffView(locked.offer(), locked.request(), staff);
	}

	// System

	/**
	 * Expires a SENT version whose {@code expiresAt} has come (the expiry timer). A version that is
	 * no longer SENT is left as it is.
	 * <p>
	 * The timer's transaction holds the timer's row; an acceptance holding the request's lock
	 * cancels that timer, so the request is locked without waiting: if it is locked, this throws
	 * {@link org.springframework.dao.PessimisticLockingFailureException} and the timer retries later
	 * (by then the acceptance has cancelled it, or the version is still SENT and expires).
	 * @return whether it expired
	 */
	@Transactional
	public boolean expire(UUID offerVersionId) {
		Optional<UUID> offerId = this.versions.findOfferId(offerVersionId);
		if (offerId.isEmpty()) {
			return false;
		}
		Locked locked = lockWithoutWaiting(offerId.get());
		OfferVersionEntity version = this.versions.findById(offerVersionId).orElseThrow();
		if (version.getStatus() != OfferStatus.SENT) {
			return false;
		}
		Instant now = this.clock.instant();
		this.workflow.version(locked.request(), locked.offer(), version, OfferEvent.EXPIRE, BookingWorkflow.SYSTEM,
				BookingRecords.SYSTEM_SOURCE, null, expired -> expired.decided(now));
		this.offers.saveAndFlush(locked.offer());
		return true;
	}

	// Internals

	private record Locked(RequestEntity request, OfferEntity offer) {

	}

	/** Locks the offer's request, then the offer. Neither is loaded before its lock. */
	private Locked lock(UUID offerId) {
		UUID requestId = this.offers.findRequestId(offerId).orElseThrow(() -> new OfferNotFoundException(offerId));
		RequestEntity request = this.requests.lockById(requestId)
			.orElseThrow(() -> new OfferNotFoundException(offerId));
		OfferEntity offer = this.offers.lockById(offerId).orElseThrow(() -> new OfferNotFoundException(offerId));
		return new Locked(request, offer);
	}

	/** As {@link #lock}, but fails at once if another transaction holds the request's lock. */
	private Locked lockWithoutWaiting(UUID offerId) {
		UUID requestId = this.offers.findRequestId(offerId).orElseThrow(() -> new OfferNotFoundException(offerId));
		RequestEntity request = this.requests.lockByIdWithoutWaiting(requestId)
			.orElseThrow(() -> new OfferNotFoundException(offerId));
		OfferEntity offer = this.offers.lockById(offerId).orElseThrow(() -> new OfferNotFoundException(offerId));
		return new Locked(request, offer);
	}

	/**
	 * When a version sent now expires: after the market's payment window, but at the latest when
	 * its first visit starts, less the minimum lead time (Q-A1-5), since a visit that has started
	 * can no longer be accepted.
	 * @throws InvalidBookingInputException if that leaves no time to accept it
	 */
	private Instant expiresAt(OfferVersionEntity version, Instant now) {
		BookingProperties.Market market = this.properties.market(this.markets.currentMarket().code());
		Instant expiresAt = now.plus(market.paymentWindow());
		Instant firstVisit = firstVisitStart(version.getSchedule(), version.getTimeZone(), now);
		if (firstVisit != null) {
			Instant latest = firstVisit.minus(market.minimumLeadTime());
			if (latest.isBefore(expiresAt)) {
				expiresAt = latest;
			}
		}
		if (!expiresAt.isAfter(now)) {
			throw new InvalidBookingInputException("The first visit starts too soon to send this offer.",
					new InputError("/schedule/startTime", "too_soon"));
		}
		return expiresAt;
	}

	/** When the schedule's first visit after {@code now} starts, or {@code null} if it has none. */
	static @Nullable Instant firstVisitStart(ScheduleRule schedule, ZoneId zone, Instant now) {
		LocalDate date = schedule.startsOn();
		LocalDate today = LocalDate.ofInstant(now, zone);
		if (date.isBefore(today)) {
			date = today;
		}
		// A weekly rule with an interval of n weeks has a slot within n weeks of any date it covers.
		LocalDate last = date.plusWeeks(53);
		for (; !date.isAfter(last); date = date.plusDays(1)) {
			LocalDate end = schedule.endsOn();
			if (end != null && date.isAfter(end)) {
				return null;
			}
			if (schedule.occursOn(date)) {
				Instant start = date.atTime(schedule.startTime()).atZone(zone).toInstant();
				if (start.isAfter(now)) {
					return start;
				}
			}
		}
		return null;
	}

	/**
	 * The deadline the customer is shown for paying the first invoice: the version's expiry, or
	 * billing's due time of the first invoice if that is earlier.
	 * <p>
	 * OPEN-QUESTION (P1.A0-C, Q11, https://github.com/zekariass/home-service/issues/72): whether
	 * billing's first-invoice due time should follow the offer's deadline, and what happens when it
	 * passes unpaid, are not settled. Placeholder: the earlier of the two, so the customer is never
	 * told a later time than billing holds them to.
	 */
	static Instant paymentDueBy(Instant expiresAt, @Nullable Instant invoiceDueAt) {
		return (invoiceDueAt != null && invoiceDueAt.isBefore(expiresAt)) ? invoiceDueAt : expiresAt;
	}

	private Locked lockOwn(UUID customerId, UUID offerId) {
		Locked locked = lock(offerId);
		if (!locked.request().getCustomerId().equals(customerId)) {
			throw new OfferNotFoundException(offerId);
		}
		return locked;
	}

	private Locked lockForStaff(UUID offerId, long lockVersion) {
		Locked locked = lock(offerId);
		RequestService.requireVersion(locked.offer().getVersion(), lockVersion);
		return locked;
	}

	/** A version the customer was sent; 404 for one they were not. */
	private OfferVersionEntity sentVersion(OfferEntity offer, int number) {
		return this.versions.findByOfferIdAndNumber(offer.id(), number)
			.filter(version -> version.getSentAt() != null)
			.orElseThrow(() -> new OfferNotFoundException(offer.id()));
	}

	private static void requireRequestIn(RequestEntity request, Set<RequestStatus> statuses) {
		if (!statuses.contains(request.getStatus())) {
			throw new BookingStateConflictException("Not allowed while the request is " + request.getStatus() + ".",
					"request status " + request.getStatus());
		}
	}

	private void transition(Locked locked, OfferVersionEntity version, OfferEvent event, Actor actor, String source,
			@Nullable String reason, Consumer<OfferVersionEntity> stamp) {
		try {
			this.workflow.version(locked.request(), locked.offer(), version, event, actor, source, reason, stamp);
		}
		catch (TransitionRejectedException ex) {
			throw RequestService.conflict(ex);
		}
	}

	/** The answers after the operator's corrections; a withheld answer may only be named with the permission. */
	private ObjectNode corrected(StaffAccess staff, String serviceCode, int formNumber, ObjectNode answers,
			@Nullable AnswersChange changes) {
		if (changes == null) {
			return answers;
		}
		if (changes.formVersion() != formNumber) {
			throw new InvalidBookingInputException("Answers are changed in the form version they were given to.",
					new InputError("/answerChanges/formVersion", "unknown_version"));
		}
		this.safeguarding.requireMayChange(staff, serviceCode, formNumber, changes);
		if (this.safeguarding.namesUnknown(serviceCode, formNumber, changes.named())) {
			// Refused before anything is applied, so the answers never hold more keys than the form
			// has questions (Safeguarding#namesUnknown).
			throw new InvalidBookingInputException("The change names a question the form does not have.",
					new InputError("/answerChanges", "unknown_question"));
		}
		List<InputError> errors = new ArrayList<>();
		NulCharacters.checkAnswers(changes.set(), "/answerChanges/set", errors);
		RequestService.throwIfAny(errors);
		return changes.applyTo(answers);
	}

	private OfferAcceptanceView acceptance(OfferEntity offer, OfferVersionEntity version, boolean created) {
		UUID agreementId = version.getAgreementId();
		UUID invoiceId = version.getInvoiceId();
		Instant acceptedAt = version.getAcceptedAt();
		Instant expiresAt = version.getExpiresAt();
		if (agreementId == null || invoiceId == null || acceptedAt == null || expiresAt == null) {
			throw new IllegalStateException("An accepted version has its agreement and invoice");
		}
		InvoiceView invoice = this.invoices.get(invoiceId);
		return new OfferAcceptanceView(offer.id(), version.getNumber(), acceptedAt, this.agreements.get(agreementId),
				invoice, paymentDueBy(expiresAt, invoice.dueAt()), created);
	}

	private Optional<OfferView> customerView(OfferEntity offer, RequestEntity request) {
		List<OfferVersionView> shown = new ArrayList<>();
		for (OfferVersionEntity version : this.versions.findByOfferIdOrderByNumberDesc(offer.id())) {
			if (version.getSentAt() == null) {
				continue;
			}
			AnswersView form = this.safeguarding.answers(version.getServiceCode(), version.getFormNumber(),
					version.getFormVersionId(), version.getAnswers(), false);
			shown.add(BookingViews.version(version, form, this.pricing.getSnapshot(version.getPriceSnapshotId()),
					false, null));
		}
		if (shown.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(new OfferView(offer.id(), offer.getReference(), offer.getRequestId(),
				request.getCustomerId(), shown, created(offer), offer.getVersion(), this.clock.instant()));
	}

	private OfferView staffView(OfferEntity offer, RequestEntity request, StaffAccess staff) {
		List<OfferVersionView> shown = new ArrayList<>();
		Set<String> viewed = new java.util.TreeSet<>();
		for (OfferVersionEntity version : this.versions.findByOfferIdOrderByNumberDesc(offer.id())) {
			boolean withhold = !staff.safeguarding();
			AnswersView form = this.safeguarding.answers(version.getServiceCode(), version.getFormNumber(),
					version.getFormVersionId(), version.getAnswers(), withhold);
			PriceSnapshotView price = this.pricing.getSnapshot(version.getPriceSnapshotId());
			UUID withdrawalNote = version.getWithdrawalNoteId();
			shown.add(BookingViews.version(version, form, price,
					withhold && this.safeguarding.pricedFromProtectedAnswer(version.getServiceCode(), price),
					(withdrawalNote != null) ? this.staffNotes.text(withdrawalNote).orElse(null) : null));
			viewed.addAll(this.safeguarding.answeredWithheld(version.getServiceCode(), version.getFormNumber(),
					version.getAnswers()));
		}
		this.safeguarding.recordViewed(staff, BookingRecords.OFFER, offer.id(), request.getCustomerId(), viewed);
		shown.sort(Comparator.comparingInt(OfferVersionView::number).reversed());
		return new OfferView(offer.id(), offer.getReference(), offer.getRequestId(), request.getCustomerId(), shown,
				created(offer), offer.getVersion(), this.clock.instant());
	}

	private static Instant created(OfferEntity offer) {
		Instant at = offer.getCreatedAt();
		if (at == null) {
			throw new IllegalStateException("A stored offer has its creation time");
		}
		return at;
	}

}
