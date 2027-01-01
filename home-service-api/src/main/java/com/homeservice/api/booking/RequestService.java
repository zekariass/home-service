package com.homeservice.api.booking;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.booking.persistence.OfferEntity;
import com.homeservice.api.booking.persistence.OfferRepository;
import com.homeservice.api.booking.persistence.OfferVersionRepository;
import com.homeservice.api.booking.persistence.OffsetPage;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.booking.persistence.RequestRepository;
import com.homeservice.api.booking.persistence.RequestStaffNoteEntity;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceFormNotFoundException;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.catalogue.VariantView;
import com.homeservice.api.catalogue.forms.AnswerError;
import com.homeservice.api.catalogue.forms.AnswerErrorCode;
import com.homeservice.api.catalogue.forms.FormDefinition;
import com.homeservice.api.catalogue.forms.FormValidation;
import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.reference.ReferenceCodeFormat;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;

import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Published API: service requests, from the customer's draft to review by staff (Design §6.1,
 * §8.3), contract {@code contracts/openapi/modules/booking.yaml}.
 * <p>
 * Every change locks the request's row first, checks the caller's {@code lockVersion} where the
 * contract has one, and changes its status only through {@link RequestLifecycle} (through
 * {@link BookingWorkflow}). Works in the caller's market scope.
 */
@Service
public class RequestService {

	static final ReferenceCodeFormat REFERENCE_FORMAT = ReferenceCodeFormat.withPrefix("RQ");

	/** Default statuses of the staff queue (contract {@code listAdminRequests}). */
	static final Set<RequestStatus> QUEUE = Set.of(RequestStatus.SUBMITTED, RequestStatus.UNDER_REVIEW,
			RequestStatus.CLARIFICATION_REQUIRED, RequestStatus.OFFERED);

	/** The statuses in which staff may change a request's details (contract {@code updateAdminRequest}). */
	static final Set<RequestStatus> STAFF_MAY_CHANGE = Set.of(RequestStatus.DRAFT, RequestStatus.SUBMITTED,
			RequestStatus.UNDER_REVIEW, RequestStatus.CLARIFICATION_REQUIRED);

	/** Audit action: staff changed a request's details on the customer's behalf. */
	static final String CHANGED_ON_BEHALF_ACTION = "booking.request.changed-on-behalf";

	/** Audit action: staff submitted a request they started on the customer's behalf. */
	static final String SUBMITTED_ON_BEHALF_ACTION = "booking.request.submitted-on-behalf";

	/** Audit action: staff withdrew a request at the customer's wish. */
	static final String WITHDRAWN_ON_BEHALF_ACTION = "booking.request.withdrawn-on-behalf";

	private final RequestRepository requests;

	private final OfferRepository offers;

	private final OfferVersionRepository versions;

	private final CatalogueService catalogue;

	private final ServiceForms forms;

	private final ServiceLocationCheck locations;

	private final MarketService markets;

	private final BusinessCalendarService calendar;

	private final BookingProperties properties;

	private final BookingWorkflow workflow;

	private final Safeguarding safeguarding;

	private final ReferenceCodeGenerator references;

	private final AuditLog audit;

	private final StaffNotes staffNotes;

	private final Clock clock;

	RequestService(RequestRepository requests, OfferRepository offers, OfferVersionRepository versions,
			CatalogueService catalogue, ServiceForms forms, ServiceLocationCheck locations, MarketService markets,
			BusinessCalendarService calendar, BookingProperties properties, BookingWorkflow workflow,
			Safeguarding safeguarding, ReferenceCodeGenerator references, AuditLog audit, StaffNotes staffNotes,
			Clock clock) {
		this.requests = requests;
		this.offers = offers;
		this.versions = versions;
		this.catalogue = catalogue;
		this.forms = forms;
		this.locations = locations;
		this.markets = markets;
		this.calendar = calendar;
		this.properties = properties;
		this.workflow = workflow;
		this.safeguarding = safeguarding;
		this.references = references;
		this.audit = audit;
		this.staffNotes = staffNotes;
		this.clock = clock;
	}

	// Other modules

	/**
	 * A request's IDs and codes, without its personal data: a plain read (no lock, no customer or
	 * staff check) for the modules that arrange work around a request (the support module's
	 * meet-and-greets). Works in the caller's market scope.
	 * @return empty if the current market has no such request
	 */
	@Transactional(readOnly = true)
	public Optional<RequestSummaryView> findSummary(UUID requestId) {
		return this.requests.findById(requestId)
			.map(request -> new RequestSummaryView(request.id(), request.getStatus(), request.getCustomerId(),
					request.getServiceCode(), request.getModel()));
	}

	// Customer

	/**
	 * A customer's requests, newest first.
	 * @param offset how many to skip
	 * @param limit how many to return at most
	 */
	@Transactional(readOnly = true)
	public List<RequestView> listOwn(UUID customerId, int offset, int limit) {
		return views(this.requests.findOwnedBy(customerId, page(offset, limit)), null);
	}

	/**
	 * Creates a DRAFT request for a customer.
	 * @throws InvalidBookingInputException if the service is not available, or a variant, model or
	 * form version is unknown
	 */
	@Transactional
	public RequestView create(UUID customerId, String serviceCode, RequestDetails details) {
		List<InputError> errors = new ArrayList<>();
		ServiceView service = activeService(serviceCode, errors);
		if (service != null) {
			checkDraft(service, details.variantCode(), details.model(),
					(details.form() != null) ? details.form().formVersion() : null, "/form/formVersion", errors);
		}
		checkNotes(details.customerNotes(), errors);
		NulCharacters.checkAnswers((details.form() != null) ? details.form().answers() : null, "/form/answers",
				errors);
		NulCharacters.checkAddress(details.serviceAddress(), "/serviceAddress/values", errors);
		NulCharacters.checkRecipient(details.recipient(), "/recipient", errors);
		throwIfAny(errors);
		String reference = this.references
			.next(REFERENCE_FORMAT, code -> this.requests.existsByReference(code.value()))
			.value();
		RequestEntity request = new RequestEntity(reference, customerId, null, RequestSource.SELF_SERVICE, serviceCode);
		request.chooseVariant(details.variantCode());
		request.chooseModel(details.model());
		if (details.form() != null) {
			request.answer(details.form().formVersion(), formVersionId(serviceCode, details.form().formVersion()),
					details.form().answers());
		}
		if (details.serviceAddress() != null) {
			request.locate(details.serviceAddress());
		}
		request.prefer(details.preferredSchedule());
		request.receiveBy(details.recipient());
		request.note(details.customerNotes());
		this.requests.saveAndFlush(request);
		this.workflow.requestCreated(request, Actor.customer(customerId.toString()), BookingRecords.CUSTOMER_SOURCE);
		return view(request, null);
	}

	/**
	 * A customer's request.
	 * @throws RequestNotFoundException if the customer has none with this ID
	 */
	@Transactional(readOnly = true)
	public RequestView getOwn(UUID customerId, UUID requestId) {
		RequestEntity request = this.requests.findById(requestId)
			.filter(found -> found.getCustomerId().equals(customerId))
			.orElseThrow(() -> new RequestNotFoundException(requestId));
		return view(request, null);
	}

	/**
	 * Changes a customer's DRAFT or CLARIFICATION_REQUIRED request.
	 * @throws RequestNotFoundException if the customer has none with this ID
	 * @throws OptimisticLockingFailureException if {@code lockVersion} is not the current one
	 * @throws BookingStateConflictException if the customer cannot change it in its status
	 * @throws InvalidBookingInputException if a variant, model or form version is unknown, or, for a
	 * request awaiting clarification, if what the change touches is not complete as at submission
	 */
	@Transactional
	public RequestView update(UUID customerId, UUID requestId, RequestChanges changes) {
		RequestEntity request = lockOwn(customerId, requestId, changes.lockVersion());
		if (!request.getStatus().customerMayChange()) {
			throw new BookingStateConflictException("The request cannot be changed in its current status.",
					"status " + request.getStatus());
		}
		change(request, changes, new ArrayList<>());
		if (request.getStatus() != RequestStatus.DRAFT) {
			// A request awaiting clarification was submitted: it stays complete, as a staff change
			// keeps it (the answers are validated and a new address has its zone resolved again).
			// The customer is told about their own answers, safeguarding ones included.
			checkComplete(request, Checks.of(changes), Set.of());
		}
		this.requests.saveAndFlush(request);
		return view(request, null);
	}

	/**
	 * Submits a customer's complete DRAFT request.
	 * @throws InvalidBookingInputException with every problem, if it is not complete
	 */
	@Transactional
	public RequestView submit(UUID customerId, UUID requestId, long lockVersion) {
		RequestEntity request = lockOwn(customerId, requestId, lockVersion);
		if (request.getStatus() != RequestStatus.DRAFT) {
			throw new BookingStateConflictException("Only a draft can be submitted.", "status " + request.getStatus());
		}
		checkComplete(request, Checks.ALL, Set.of());
		Instant now = this.clock.instant();
		request.submitted(now, this.calendar.businessDeadline(market().quoteSla()));
		transition(request, RequestEvent.SUBMIT, Actor.customer(customerId.toString()),
				new RequestLifecycle.Context(false), BookingRecords.CUSTOMER_SOURCE, null);
		this.requests.saveAndFlush(request);
		return view(request, null);
	}

	/** The customer's reply to a clarification question: CLARIFICATION_REQUIRED to UNDER_REVIEW. */
	@Transactional
	public RequestView respondToClarification(UUID customerId, UUID requestId, long lockVersion, String message) {
		RequestEntity request = lockOwn(customerId, requestId, lockVersion);
		transition(request, RequestEvent.RESPOND, Actor.customer(customerId.toString()), RequestLifecycle.Context.NONE,
				BookingRecords.CUSTOMER_SOURCE, null);
		request.clarify(message, this.clock.instant());
		this.requests.saveAndFlush(request);
		return view(request, null);
	}

	/** The customer withdraws their request, with the offer's open versions. */
	@Transactional
	public RequestView withdraw(UUID customerId, UUID requestId, long lockVersion, @Nullable String reason) {
		RequestEntity request = lockOwn(customerId, requestId, lockVersion);
		// The customer's words stay on the request, which can be erased; the history only says a
		// reason was given.
		transition(request, RequestEvent.WITHDRAW, Actor.customer(customerId.toString()),
				RequestLifecycle.Context.NONE, BookingRecords.CUSTOMER_SOURCE,
				(reason == null) ? null : BookingRecords.CUSTOMER_REASON);
		request.withdrawnBecause(reason);
		this.requests.saveAndFlush(request);
		return view(request, null);
	}

	// Staff

	/**
	 * The staff work queue, by SLA due time.
	 * @param statuses the statuses to list; empty for the default queue, or for any status when a
	 * reference or customer is given
	 */
	@Transactional
	public List<RequestView> queue(StaffAccess staff, Collection<RequestStatus> statuses,
			@Nullable String serviceCode, @Nullable String reference, @Nullable UUID customerId, int offset,
			int limit) {
		Collection<RequestStatus> listed = statuses;
		if (listed.isEmpty()) {
			listed = (reference != null || customerId != null) ? Set.of(RequestStatus.values()) : QUEUE;
		}
		return views(this.requests.findQueue(listed, serviceCode, reference, customerId, page(offset, limit)), staff);
	}

	/**
	 * A request as staff see it. Read-write: showing safeguarding answers is audited.
	 * @throws RequestNotFoundException if the market has none with this ID
	 */
	@Transactional
	public RequestView getForStaff(StaffAccess staff, UUID requestId) {
		RequestEntity request = this.requests.findById(requestId)
			.orElseThrow(() -> new RequestNotFoundException(requestId));
		return view(request, staff);
	}

	/** SUBMITTED (or CLARIFICATION_REQUIRED) to UNDER_REVIEW. */
	@Transactional
	public RequestView startReview(StaffAccess staff, UUID requestId, long lockVersion) {
		RequestEntity request = lockForStaff(requestId, lockVersion);
		transition(request, RequestEvent.START_REVIEW, staff.actor(), RequestLifecycle.Context.NONE,
				BookingRecords.STAFF_SOURCE, null);
		this.requests.saveAndFlush(request);
		return view(request, staff);
	}

	/** UNDER_REVIEW to CLARIFICATION_REQUIRED, with the question the customer sees. */
	@Transactional
	public RequestView requestClarification(StaffAccess staff, UUID requestId, long lockVersion, String message) {
		RequestEntity request = lockForStaff(requestId, lockVersion);
		transition(request, RequestEvent.REQUEST_CLARIFICATION, staff.actor(), RequestLifecycle.Context.NONE,
				BookingRecords.STAFF_SOURCE, null);
		request.askForClarification(message, this.clock.instant());
		this.requests.saveAndFlush(request);
		return view(request, staff);
	}

	/**
	 * To DECLINED. The internal reason is kept as an erasable staff note; the history carries only
	 * the note's ID.
	 * @throws StaffReasonInvalidException if the reason is blank or holds a NUL character
	 */
	@Transactional
	public RequestView decline(StaffAccess staff, UUID requestId, long lockVersion, String reason) {
		RequestEntity request = lockForStaff(requestId, lockVersion);
		if (StaffNotes.invalid(reason)) {
			throw new StaffReasonInvalidException();
		}
		UUID noteId = note(request, RequestStaffNoteEntity.Kind.DECLINE, reason, staff);
		transition(request, RequestEvent.DECLINE, staff.actor(), RequestLifecycle.Context.NONE,
				BookingRecords.STAFF_SOURCE, BookingRecords.staffNoteReason(noteId));
		this.requests.saveAndFlush(request);
		return view(request, staff);
	}

	// Staff on the customer's behalf (assisted journeys, Design §6.2)

	/**
	 * Staff record what the customer said, for example on the phone (contract
	 * {@code updateAdminRequest}): the fields sent change, the others are kept, and answers change
	 * one by one. A submitted request stays complete: what the change touches is checked again as
	 * at submission, and a new address has its coverage zone resolved again. Changing a request
	 * never changes an offer version, which has its own copy of the terms.
	 * <p>
	 * Every change is recorded in the AuditLog ({@value #CHANGED_ON_BEHALF_ACTION}) with the names
	 * of the fields and questions it changed, never their values. The reason, often the customer's
	 * own words, is kept as an erasable staff note on the request ({@code request_staff_notes});
	 * the audit entry only says that one was given, with the note's ID.
	 * <p>
	 * OPEN-QUESTION (P1.A1b, Q-A1b-1, https://github.com/zekariass/home-service/issues/72): the
	 * design does not say how staff confirm that a caller is the customer, or whether the customer
	 * confirms a change staff recorded for them. Placeholder: no verification step; the staff user
	 * is the recorded actor, and a change reaches the customer's commercial terms only as a revised
	 * offer they accept themselves. OPEN-QUESTION (P1.A1b, Q-A1b-2, same issue): whether the
	 * customer is told that staff changed their request. Placeholder: a change publishes no event.
	 * @param reason why staff changed it; required once the request is submitted
	 * @throws RequestNotFoundException if the market has no request with this ID
	 * @throws OptimisticLockingFailureException if {@code lockVersion} is not the current one
	 * @throws BookingStateConflictException if the request is past review (OFFERED or later)
	 * @throws StaffReasonRequiredException if the request is submitted and no reason is given
	 * @throws SafeguardingAccessDeniedException if the change touches safeguarding answers and
	 * staff lack the permission (contract FormAnswersChange, Q18; see
	 * {@link Safeguarding#requireMayChange})
	 * @throws InvalidBookingInputException with every problem found
	 */
	@Transactional
	public RequestView updateForStaff(StaffAccess staff, UUID requestId, RequestChanges changes,
			@Nullable String reason) {
		RequestEntity request = lockForStaff(requestId, changes.lockVersion());
		RequestStatus status = request.getStatus();
		if (!STAFF_MAY_CHANGE.contains(status)) {
			throw new BookingStateConflictException("The request cannot be changed in its current status.",
					"status " + status);
		}
		if (status != RequestStatus.DRAFT && reason == null) {
			throw new StaffReasonRequiredException();
		}
		AnswersChange form = changes.form();
		if (form != null) {
			this.safeguarding.requireMayChange(staff, request.getServiceCode(), request.getFormNumber(), form);
		}
		List<InputError> errors = new ArrayList<>();
		if (reason != null && StaffNotes.invalid(reason)) {
			errors.add(new InputError("/reason", "invalid"));
		}
		if (form != null && namesUnknown(request.getServiceCode(), form)) {
			// Refused before anything is applied, so the stored answers never hold more keys than
			// the form has questions (Safeguarding#namesUnknown).
			errors.add(new InputError("/form", "unknown_question"));
		}
		if (changes.recipient() != null && changes.recipient().value() instanceof Recipient.Account) {
			// OPEN-QUESTION (P1.A1b, Q-A1b-3, https://github.com/zekariass/home-service/issues/72):
			// a recipient with their own account must be a customer of the market, and no module
			// publishes a way to check that an account exists. Placeholder: refused.
			errors.add(new InputError("/recipient/type", "not_supported"));
		}
		change(request, changes, errors);
		if (status != RequestStatus.DRAFT) {
			checkComplete(request, Checks.of(changes), masked(staff, request));
		}
		Map<String, Object> details = new java.util.LinkedHashMap<>();
		details.put("status", status.name());
		details.put("fields", changedFields(changes));
		if (form != null) {
			details.put("questions", form.named().stream().sorted().toList());
		}
		details.put("reasonRecorded", reason != null);
		if (reason != null) {
			details.put("staffNoteId", note(request, RequestStaffNoteEntity.Kind.CHANGE, reason, staff).toString());
		}
		this.audit.append(new AuditRecord(staff.actor(), CHANGED_ON_BEHALF_ACTION, BookingRecords.REQUEST,
				request.id().toString(), MarketScope.require(), details));
		this.requests.saveAndFlush(request);
		return view(request, staff);
	}

	/**
	 * Submits a complete DRAFT that staff started on the customer's behalf (contract
	 * {@code submitRequestOnBehalf}), with the checks of the customer's own submission. A customer's
	 * own draft is submitted only by the customer: refused with 409 before its completeness is
	 * checked. For staff without the safeguarding permission, a problem with a withheld answer is
	 * the generic 403, not a 422 that would point at it (Q18 (c)). Recorded in the AuditLog
	 * ({@value #SUBMITTED_ON_BEHALF_ACTION}).
	 * @throws BookingStateConflictException if the request is not a draft staff started
	 * @throws InvalidBookingInputException with every problem, if it is not complete
	 * @throws SafeguardingAccessDeniedException if a withheld answer has a problem and staff lack
	 * the permission
	 */
	@Transactional
	public RequestView submitOnBehalf(StaffAccess staff, UUID requestId, long lockVersion) {
		RequestEntity request = lockForStaff(requestId, lockVersion);
		if (request.getStatus() != RequestStatus.DRAFT) {
			throw new BookingStateConflictException("Only a draft can be submitted.", "status " + request.getStatus());
		}
		RequestLifecycle.Context context = new RequestLifecycle.Context(request.getCreatedByStaffId() != null);
		try {
			// The table decides first (it changes nothing), so a customer's own draft is refused
			// whatever it holds.
			RequestLifecycle.TABLE.apply(request.getStatus(), RequestEvent.SUBMIT_ON_BEHALF, staff.actor(), context);
		}
		catch (TransitionRejectedException ex) {
			throw conflict(ex);
		}
		checkComplete(request, Checks.ALL, masked(staff, request));
		request.submitted(this.clock.instant(), this.calendar.businessDeadline(market().quoteSla()));
		transition(request, RequestEvent.SUBMIT_ON_BEHALF, staff.actor(), context, BookingRecords.STAFF_SOURCE, null);
		this.audit.append(new AuditRecord(staff.actor(), SUBMITTED_ON_BEHALF_ACTION, BookingRecords.REQUEST,
				request.id().toString(), MarketScope.require(), Map.of()));
		this.requests.saveAndFlush(request);
		return view(request, staff);
	}

	/**
	 * Withdraws a request at the customer's wish, for example said on the phone (contract
	 * {@code withdrawRequestOnBehalf}): the transition of the customer's own withdrawal, with the
	 * staff user as actor, and the offer's open versions withdrawn with it. The reason is kept as an
	 * erasable staff note; the status history and the AuditLog entry
	 * ({@value #WITHDRAWN_ON_BEHALF_ACTION}) carry only the note's ID. The verification and
	 * notification questions of {@link #updateForStaff} (Q-A1b-1, Q-A1b-2) apply; like every
	 * transition, it publishes {@link RequestStatusChanged}.
	 * @param reason the internal reason, which can hold what the customer said
	 * @throws StaffReasonInvalidException if the reason is blank or holds a NUL character
	 */
	@Transactional
	public RequestView withdrawOnBehalf(StaffAccess staff, UUID requestId, long lockVersion, String reason) {
		RequestEntity request = lockForStaff(requestId, lockVersion);
		if (StaffNotes.invalid(reason)) {
			throw new StaffReasonInvalidException();
		}
		RequestStatus from = request.getStatus();
		UUID noteId = note(request, RequestStaffNoteEntity.Kind.WITHDRAWAL, reason, staff);
		transition(request, RequestEvent.WITHDRAW, staff.actor(), RequestLifecycle.Context.NONE,
				BookingRecords.STAFF_SOURCE, BookingRecords.staffNoteReason(noteId));
		this.audit.append(new AuditRecord(staff.actor(), WITHDRAWN_ON_BEHALF_ACTION, BookingRecords.REQUEST,
				request.id().toString(), MarketScope.require(),
				Map.of("from", from.name(), "reasonRecorded", true, "staffNoteId", noteId.toString())));
		this.requests.saveAndFlush(request);
		return view(request, staff);
	}

	/** Keeps a staff reason as an erasable note on the request; returns its ID. */
	private UUID note(RequestEntity request, RequestStaffNoteEntity.Kind kind, String text, StaffAccess staff) {
		return this.staffNotes.record(request.id(), kind, text, staff);
	}

	/** Whether a staff change names a question its form version does not have. */
	private boolean namesUnknown(String serviceCode, AnswersChange form) {
		try {
			return this.safeguarding.namesUnknown(serviceCode, form.formVersion(), form.named());
		}
		catch (ServiceFormNotFoundException ex) {
			// Refused with unknown_version by the change's own checks.
			return false;
		}
	}

	/** The questions whose validation problems staff must not be told about (Q18 (c)). */
	private Set<String> masked(StaffAccess staff, RequestEntity request) {
		Integer formNumber = request.getFormNumber();
		if (staff.safeguarding() || formNumber == null) {
			return Set.of();
		}
		try {
			return this.safeguarding.withheldQuestions(request.getServiceCode(), formNumber);
		}
		catch (ServiceFormNotFoundException ex) {
			return Set.of();
		}
	}

	/** The names of the fields a change sets or removes, never their values. */
	private static List<String> changedFields(RequestChanges changes) {
		List<String> fields = new ArrayList<>();
		if (changes.variantCode() != null) {
			fields.add("variantCode");
		}
		if (changes.model() != null) {
			fields.add("model");
		}
		if (changes.form() != null) {
			fields.add("form");
		}
		if (changes.serviceAddress() != null) {
			fields.add("serviceAddress");
		}
		if (changes.preferredSchedule() != null) {
			fields.add("preferredSchedule");
		}
		if (changes.recipient() != null) {
			fields.add("recipient");
		}
		if (changes.customerNotes() != null) {
			fields.add("customerNotes");
		}
		return List.copyOf(fields);
	}

	// Internals

	private RequestEntity lockOwn(UUID customerId, UUID requestId, long lockVersion) {
		RequestEntity request = this.requests.lockById(requestId)
			.filter(found -> found.getCustomerId().equals(customerId))
			.orElseThrow(() -> new RequestNotFoundException(requestId));
		requireVersion(request.getVersion(), lockVersion);
		return request;
	}

	private RequestEntity lockForStaff(UUID requestId, long lockVersion) {
		RequestEntity request = this.requests.lockById(requestId)
			.orElseThrow(() -> new RequestNotFoundException(requestId));
		requireVersion(request.getVersion(), lockVersion);
		return request;
	}

	static void requireVersion(long current, long expected) {
		if (current != expected) {
			throw new OptimisticLockingFailureException("The record changed since it was read");
		}
	}

	private void transition(RequestEntity request, RequestEvent event, Actor actor, RequestLifecycle.Context context,
			String source, @Nullable String reason) {
		try {
			this.workflow.request(request, event, actor, context, source, reason);
		}
		catch (TransitionRejectedException ex) {
			throw conflict(ex);
		}
	}

	static BookingStateConflictException conflict(TransitionRejectedException ex) {
		String reason = switch (ex.reason()) {
			case GUARD_FAILED -> "guard " + ex.guard();
			case ACTOR_NOT_ALLOWED -> "actor " + ex.actorType();
			default -> "status " + ex.state();
		};
		return new BookingStateConflictException("Not allowed in the current state.", reason);
	}

	/**
	 * Checks and applies a change.
	 * @param errors problems the caller found already, thrown with the change's own
	 */
	private void change(RequestEntity request, RequestChanges changes, List<InputError> errors) {
		ServiceView service = activeService(request.getServiceCode(), errors);
		if (service != null) {
			checkDraft(service, changes.variantCode(), changes.model(),
					(changes.form() != null) ? changes.form().formVersion() : null, "/form/formVersion", errors);
		}
		if (changes.customerNotes() != null) {
			checkNotes(changes.customerNotes().value(), errors);
		}
		if (changes.form() != null) {
			NulCharacters.checkAnswers(changes.form().set(), "/form/set", errors);
		}
		NulCharacters.checkAddress(changes.serviceAddress(), "/serviceAddress/values", errors);
		if (changes.recipient() != null) {
			NulCharacters.checkRecipient(changes.recipient().value(), "/recipient", errors);
		}
		throwIfAny(errors);
		if (changes.variantCode() != null) {
			request.chooseVariant(changes.variantCode());
		}
		if (changes.model() != null) {
			request.chooseModel(changes.model());
		}
		if (changes.form() != null) {
			AnswersChange form = changes.form();
			request.answer(form.formVersion(), formVersionId(request.getServiceCode(), form.formVersion()),
					form.applyTo(kept(request, form.formVersion())));
		}
		if (changes.serviceAddress() != null) {
			request.locate(changes.serviceAddress());
		}
		if (changes.preferredSchedule() != null) {
			request.prefer(changes.preferredSchedule());
		}
		if (changes.recipient() != null) {
			request.receiveBy(changes.recipient().value());
		}
		if (changes.customerNotes() != null) {
			request.note(changes.customerNotes().value());
		}
	}

	/**
	 * The customer's notes may not hold a NUL character: PostgreSQL cannot store one in text, and
	 * the notes are copied to the agreement's job details at acceptance (P1.SL2), where it would
	 * fail the acceptance with a server error. Refused here, where the customer can correct it.
	 */
	static void checkNotes(@Nullable String notes, List<InputError> errors) {
		if (notes != null && notes.indexOf('\u0000') >= 0) {
			errors.add(new InputError("/customerNotes", "invalid"));
		}
	}

	private @Nullable ServiceView activeService(String serviceCode, List<InputError> errors) {
		try {
			return this.catalogue.getActiveService(serviceCode);
		}
		catch (ServiceNotFoundException ex) {
			errors.add(new InputError("/serviceCode", "not_available"));
			return null;
		}
	}

	private void checkDraft(ServiceView service, @Nullable String variantCode, @Nullable ServiceModel model,
			@Nullable Integer formVersion, String formPointer, List<InputError> errors) {
		if (variantCode != null && service.variants().stream().map(VariantView::code).noneMatch(variantCode::equals)) {
			errors.add(new InputError("/variantCode", "unknown"));
		}
		if (model != null && !service.models().contains(model)) {
			errors.add(new InputError("/model", "not_allowed"));
		}
		if (formVersion != null) {
			try {
				this.forms.getPublishedForm(service.code(), formVersion);
			}
			catch (ServiceFormNotFoundException ex) {
				errors.add(new InputError(formPointer, "unknown_version"));
			}
		}
	}

	/**
	 * The stored answers a change to this form version starts from: all of them for the request's
	 * own version; for another version (contract FormAnswersChange), those to questions it still
	 * has, which are validated against it with the rest of the form.
	 */
	private ObjectNode kept(RequestEntity request, int formVersion) {
		ObjectNode stored = request.getAnswers();
		if (stored == null) {
			return JsonNodeFactory.instance.objectNode();
		}
		if (Integer.valueOf(formVersion).equals(request.getFormNumber())) {
			return stored;
		}
		FormDefinition target = this.forms.getPublishedForm(request.getServiceCode(), formVersion).form();
		ObjectNode kept = JsonNodeFactory.instance.objectNode();
		for (String question : stored.propertyNames()) {
			if (target.question(question).isPresent()) {
				kept.set(question, stored.get(question).deepCopy());
			}
		}
		return kept;
	}

	private UUID formVersionId(String serviceCode, int formVersion) {
		return this.forms.getPublishedForm(serviceCode, formVersion).versionId();
	}

	/**
	 * Which parts of a request {@link #checkComplete} checks: all of them at submission; after a
	 * staff change of a submitted request, those the change touched.
	 */
	record Checks(boolean model, boolean form, boolean address, boolean schedule) {

		static final Checks ALL = new Checks(true, true, true, true);

		/**
		 * The parts a change touched. Its variant and model were checked with the change; a new
		 * model must still fit the schedule.
		 */
		static Checks of(RequestChanges changes) {
			return new Checks(false, changes.form() != null, changes.serviceAddress() != null,
					changes.preferredSchedule() != null || changes.model() != null);
		}

	}

	/**
	 * Checks that a request is complete (contract {@code submitMyRequest}), or the parts of it a
	 * change touched, and stores the normalised answers and the coverage zone of its address.
	 */
	/**
	 * @param masked questions whose problems are refused with the generic safeguarding 403 instead
	 * of a 422 that would point at them (staff without the permission, Q18 (c))
	 */
	private void checkComplete(RequestEntity request, Checks checks, Set<String> masked) {
		List<InputError> errors = new ArrayList<>();
		ServiceView service = activeService(request.getServiceCode(), errors);
		if (service == null) {
			throwIfAny(errors);
			return;
		}
		ServiceModel model = request.getModel();
		if (checks.model()) {
			if (model == null) {
				errors.add(new InputError("/model", "required"));
			}
			checkDraft(service, request.getVariantCode(), model, null, "/form/formVersion", errors);
		}
		ObjectNode answers = request.getAnswers();
		Integer formNumber = request.getFormNumber();
		ObjectNode normalized = null;
		if (checks.form() && (answers == null || formNumber == null)) {
			errors.add(new InputError("/form", "required"));
		}
		else if (checks.form() && answers != null && formNumber != null) {
			try {
				FormValidation validation = this.forms.check(service.code(), formNumber, answers);
				for (AnswerError error : validation.errors()) {
					errors.add(new InputError(
							(error.question() == null || error.code() == AnswerErrorCode.UNKNOWN_QUESTION)
									? "/form/answers" : "/form/answers/" + error.question(),
							error.code().code()));
				}
				normalized = validation.normalized();
			}
			catch (ServiceFormNotFoundException ex) {
				errors.add(new InputError("/form/formVersion", "unknown_version"));
			}
		}
		Map<String, String> address = request.getServiceAddress();
		ServiceLocationCheck.Result location = null;
		if (checks.address() && address == null) {
			errors.add(new InputError("/serviceAddress", "required"));
		}
		else if (checks.address() && address != null) {
			location = this.locations.check(address, service.zoneIds(), "/serviceAddress");
			errors.addAll(location.errors());
		}
		ScheduleRule schedule = request.getPreferredSchedule();
		if (checks.schedule() && schedule == null) {
			errors.add(new InputError("/preferredSchedule", "required"));
		}
		else if (checks.schedule() && schedule != null) {
			ZoneId zone = (location != null && location.timeZone() != null) ? location.timeZone()
					: this.markets.currentMarket().timeZone();
			errors.addAll(checkSchedule(schedule, model, zone, "/preferredSchedule"));
		}
		if (errors.stream().anyMatch(error -> masked.stream()
			.anyMatch(question -> error.pointer().equals("/form/answers/" + question)))) {
			throw new SafeguardingAccessDeniedException();
		}
		throwIfAny(errors);
		if (normalized != null && formNumber != null && request.getFormVersionId() != null) {
			request.answer(formNumber, request.getFormVersionId(), normalized);
		}
		if (location != null) {
			request.resolveZone(location.zoneId());
		}
	}

	/** A schedule's problems: it must fit the model and not start in the past. */
	List<InputError> checkSchedule(ScheduleRule schedule, @Nullable ServiceModel model, ZoneId zone, String pointer) {
		List<InputError> errors = new ArrayList<>();
		boolean oneTime = schedule instanceof ScheduleRule.OneTime;
		if (model != null && oneTime != (model == ServiceModel.ONE_TIME_VISIT)) {
			errors.add(new InputError(pointer + "/type", "does_not_fit_model"));
		}
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), zone);
		if (schedule.startsOn().isBefore(today)) {
			errors.add(new InputError(pointer + (oneTime ? "/date" : "/startsOn"), "in_the_past"));
		}
		return errors;
	}

	static void throwIfAny(List<InputError> errors) {
		if (!errors.isEmpty()) {
			throw new InvalidBookingInputException("The request is not complete or not valid.", errors);
		}
	}

	private BookingProperties.Market market() {
		return this.properties.market(this.markets.currentMarket().code());
	}

	/** One more than asked for, so the caller knows whether there is a next page. */
	private static OffsetPage page(int offset, int limit) {
		return new OffsetPage(offset, limit + 1);
	}

	private List<RequestView> views(List<RequestEntity> entities, @Nullable StaffAccess staff) {
		List<UUID> ids = entities.stream().map(RequestEntity::id).toList();
		Map<UUID, OfferEntity> offersByRequest = ids.isEmpty() ? Map.of()
				: this.offers.findByRequestIdIn(ids).stream()
					.collect(Collectors.toMap(OfferEntity::getRequestId, Function.identity()));
		Set<UUID> sent = offersByRequest.isEmpty() ? Set.of()
				: Set.copyOf(this.versions.findSentOfferIds(
						offersByRequest.values().stream().map(OfferEntity::id).toList()));
		return entities.stream().map(request -> {
			OfferEntity offer = offersByRequest.get(request.id());
			return BookingViews.request(request, null, (offer != null) ? offer.id() : null,
					offer != null && sent.contains(offer.id()));
		}).toList();
	}

	RequestView view(RequestEntity request, @Nullable StaffAccess staff) {
		OfferEntity offer = this.offers.findByRequestId(request.id()).orElse(null);
		boolean sent = offer != null && !this.versions.findSentOfferIds(List.of(offer.id())).isEmpty();
		AnswersView form = null;
		if (request.getAnswers() != null && request.getFormNumber() != null && request.getFormVersionId() != null) {
			boolean withhold = staff != null && !staff.safeguarding();
			form = this.safeguarding.answers(request.getServiceCode(), request.getFormNumber(),
					request.getFormVersionId(), request.getAnswers(), withhold);
			if (staff != null) {
				this.safeguarding.recordViewed(staff, BookingRecords.REQUEST, request.id(), request.getCustomerId(), this.safeguarding
					.answeredWithheld(request.getServiceCode(), request.getFormNumber(), request.getAnswers()));
			}
		}
		return BookingViews.request(request, form, (offer != null) ? offer.id() : null, sent);
	}

}
