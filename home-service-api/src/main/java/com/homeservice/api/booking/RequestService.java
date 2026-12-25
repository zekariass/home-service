package com.homeservice.api.booking;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.booking.persistence.OfferEntity;
import com.homeservice.api.booking.persistence.OfferRepository;
import com.homeservice.api.booking.persistence.OfferVersionRepository;
import com.homeservice.api.booking.persistence.OffsetPage;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.booking.persistence.RequestRepository;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceFormNotFoundException;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.catalogue.VariantView;
import com.homeservice.api.catalogue.forms.AnswerError;
import com.homeservice.api.catalogue.forms.AnswerErrorCode;
import com.homeservice.api.catalogue.forms.FormValidation;
import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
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

	private final Clock clock;

	RequestService(RequestRepository requests, OfferRepository offers, OfferVersionRepository versions,
			CatalogueService catalogue, ServiceForms forms, ServiceLocationCheck locations, MarketService markets,
			BusinessCalendarService calendar, BookingProperties properties, BookingWorkflow workflow,
			Safeguarding safeguarding, ReferenceCodeGenerator references, Clock clock) {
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
		this.clock = clock;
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
	 * @throws InvalidBookingInputException if a variant, model or form version is unknown
	 */
	@Transactional
	public RequestView update(UUID customerId, UUID requestId, RequestChanges changes) {
		RequestEntity request = lockOwn(customerId, requestId, changes.lockVersion());
		if (!request.getStatus().customerMayChange()) {
			throw new BookingStateConflictException("The request cannot be changed in its current status.",
					"status " + request.getStatus());
		}
		change(request, changes);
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
		checkComplete(request);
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

	/** To DECLINED, with the internal reason kept in the history. */
	@Transactional
	public RequestView decline(StaffAccess staff, UUID requestId, long lockVersion, String reason) {
		RequestEntity request = lockForStaff(requestId, lockVersion);
		transition(request, RequestEvent.DECLINE, staff.actor(), RequestLifecycle.Context.NONE,
				BookingRecords.STAFF_SOURCE, reason);
		this.requests.saveAndFlush(request);
		return view(request, staff);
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

	private void change(RequestEntity request, RequestChanges changes) {
		List<InputError> errors = new ArrayList<>();
		ServiceView service = activeService(request.getServiceCode(), errors);
		if (service != null) {
			checkDraft(service, changes.variantCode(), changes.model(),
					(changes.form() != null) ? changes.form().formVersion() : null, "/form/formVersion", errors);
		}
		if (changes.customerNotes() != null) {
			checkNotes(changes.customerNotes().value(), errors);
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
			ObjectNode current = (request.getAnswers() != null && Integer.valueOf(form.formVersion())
				.equals(request.getFormNumber())) ? request.getAnswers() : JsonNodeFactory.instance.objectNode();
			request.answer(form.formVersion(), formVersionId(request.getServiceCode(), form.formVersion()),
					form.applyTo(current));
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

	private UUID formVersionId(String serviceCode, int formVersion) {
		return this.forms.getPublishedForm(serviceCode, formVersion).versionId();
	}

	/**
	 * Checks that a request is complete (contract {@code submitMyRequest}) and stores the
	 * normalised answers and the coverage zone of its address.
	 */
	private void checkComplete(RequestEntity request) {
		List<InputError> errors = new ArrayList<>();
		ServiceView service = activeService(request.getServiceCode(), errors);
		if (service == null) {
			throwIfAny(errors);
			return;
		}
		ServiceModel model = request.getModel();
		if (model == null) {
			errors.add(new InputError("/model", "required"));
		}
		checkDraft(service, request.getVariantCode(), model, null, "/form/formVersion", errors);
		ObjectNode answers = request.getAnswers();
		Integer formNumber = request.getFormNumber();
		ObjectNode normalized = null;
		if (answers == null || formNumber == null) {
			errors.add(new InputError("/form", "required"));
		}
		else {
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
		if (address == null) {
			errors.add(new InputError("/serviceAddress", "required"));
		}
		else {
			location = this.locations.check(address, service.zoneIds(), "/serviceAddress");
			errors.addAll(location.errors());
		}
		ScheduleRule schedule = request.getPreferredSchedule();
		if (schedule == null) {
			errors.add(new InputError("/preferredSchedule", "required"));
		}
		else {
			ZoneId zone = (location != null && location.timeZone() != null) ? location.timeZone()
					: this.markets.currentMarket().timeZone();
			errors.addAll(checkSchedule(schedule, model, zone, "/preferredSchedule"));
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
				this.safeguarding.recordViewed(staff, BookingRecords.REQUEST, request.id(),
						this.safeguarding.protectedQuestions(request.getServiceCode(), request.getFormNumber())
							.stream().filter(request.getAnswers()::has).toList());
			}
		}
		return BookingViews.request(request, form, (offer != null) ? offer.id() : null, sent);
	}

}
