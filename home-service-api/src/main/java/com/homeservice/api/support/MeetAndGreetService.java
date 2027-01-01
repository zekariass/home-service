package com.homeservice.api.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.booking.RequestService;
import com.homeservice.api.booking.RequestStatus;
import com.homeservice.api.booking.RequestSummaryView;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementNotFoundException;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.access.MeetAndGreetStatusChanged;
import com.homeservice.api.shared.access.SensitiveDetailsAccess;
import com.homeservice.api.shared.access.SensitiveDetailsAccessLog;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.support.MeetAndGreetLifecycle.Event;
import com.homeservice.api.support.SafeguardingRequirementsView.RequirementSet;
import com.homeservice.api.support.persistence.MeetAndGreetEntity;
import com.homeservice.api.support.persistence.MeetAndGreetRepository;
import com.homeservice.api.support.persistence.SafeguardingStaffNoteEntity;
import com.homeservice.api.support.persistence.SafeguardingStaffNoteRepository;

/**
 * Meet-and-greet records (support.yaml MEET-AND-GREET; Design §4.2 step 3, §12.4). Staff arrange
 * one for a booking request or a scheduling agreement of a service whose requirements include a
 * MEET_AND_GREET, record how it went, and the safeguarding officer approves or rejects it; only an
 * APPROVED one counts for the provider's clearance with that household in that category.
 * <p>
 * The rules of Q6, every one an ILLUSTRATIVE placeholder for the owner to confirm:
 * <ul>
 * <li>(a) the officer ({@link SafeguardingPermissions#APPROVE}) who decides never recorded the
 * outcome and never conducted it (403, and the table's guard and a database check behind it);</li>
 * <li>(b) the provider is cleared for every other requirement of the service when it is scheduled
 * and again when a SUITABLE outcome is recorded (422 {@code provider_not_cleared});</li>
 * <li>(c) after a REVOKED one, only the officer may schedule another for the same provider,
 * household and category (403);</li>
 * <li>(d) video counts like in person, except for a PLACEMENT in a category the market lists
 * ({@code inPersonFirstPlacementCategoryCodes}, seeded [childcare]): its FIRST meet-and-greet of a
 * provider with a household is in person (422 {@code in_person_required} at {@code /mode}; owner
 * decision on Q6, 2026-12-31), and only an APPROVED in-person one clears the provider for it
 * (owner decision 2027-01-01, {@link SafeguardingClearances#inPersonOnly}). "First" means no
 * APPROVED or EXPIRED in-person one with them exists in the category, whatever visit it was held
 * for: an earlier in-person approval for a one-time visit counts, a video one never does, and a
 * new one after a revocation is in person too.</li>
 * </ul>
 * The household is the recipient customer of the request or agreement (Q5). Free text goes only
 * into safeguarding staff notes, never into the history, the AuditLog or a log line. Works in the
 * caller's market scope.
 * <p>
 * OPEN-QUESTION (P1.S0-C, Q6; https://github.com/zekariass/home-service/pull/95): the owner accepted
 * the register's recommendation; the rules stay labelled illustrative until the safeguarding
 * officer confirms them.
 */
@Service
public class MeetAndGreetService {

	/** The AuditLog action of the officer's decision. */
	public static final String DECIDED_ACTION = "support.meet-and-greet.decided";

	/** The AuditLog action of a revocation. */
	public static final String REVOKED_ACTION = "support.meet-and-greet.revoked";

	/** The access log's section, purpose and operation of a read of the staff notes. */
	static final String NOTES_SECTION = "staff-notes";

	static final String NOTES_PURPOSE = "safeguarding-review";

	static final String GET_OPERATION = "getAdminMeetAndGreet";

	static final String SOURCE = "admin-console";

	static final String OPEN_CONSTRAINT = "meet_and_greets_one_open";

	static final String APPROVED_CONSTRAINT = "meet_and_greets_one_approved";

	static final String IDEMPOTENCY_CONSTRAINT = "meet_and_greets_idempotency_key";

	private static final Set<String> OPEN_OR_APPROVED = Set.of(MeetAndGreetStatus.SCHEDULED.name(),
			MeetAndGreetStatus.AWAITING_APPROVAL.name(), MeetAndGreetStatus.APPROVED.name());

	private static final Set<String> REVOKED = Set.of(MeetAndGreetStatus.REVOKED.name());

	/** The statuses of a meet-and-greet that was held and counted: after one, the next may be by video. */
	private static final Set<String> COUNTED = Set.of(MeetAndGreetStatus.APPROVED.name(),
			MeetAndGreetStatus.EXPIRED.name());

	/** Request statuses in which no meet-and-greet is arranged any more. */
	private static final Set<RequestStatus> CLOSED_REQUESTS = Set.of(RequestStatus.DRAFT, RequestStatus.ACCEPTED,
			RequestStatus.WITHDRAWN, RequestStatus.DECLINED, RequestStatus.EXPIRED);

	private final MeetAndGreetRepository meetAndGreets;

	private final SafeguardingStaffNoteRepository notes;

	private final SafeguardingClearances clearances;

	private final SafeguardingRequirements requirements;

	private final CatalogueService catalogue;

	private final ProviderDirectory providers;

	private final RequestService requests;

	private final AgreementService agreements;

	private final MarketPermissions permissions;

	private final StatusHistory history;

	private final AuditLog audit;

	private final SensitiveDetailsAccessLog accessLog;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	MeetAndGreetService(MeetAndGreetRepository meetAndGreets, SafeguardingStaffNoteRepository notes,
			SafeguardingClearances clearances, SafeguardingRequirements requirements, CatalogueService catalogue,
			ProviderDirectory providers, RequestService requests, AgreementService agreements,
			MarketPermissions permissions, StatusHistory history, AuditLog audit, SensitiveDetailsAccessLog accessLog,
			ApplicationEventPublisher events, Clock clock) {
		this.meetAndGreets = meetAndGreets;
		this.notes = notes;
		this.clearances = clearances;
		this.requirements = requirements;
		this.catalogue = catalogue;
		this.providers = providers;
		this.requests = requests;
		this.agreements = agreements;
		this.permissions = permissions;
		this.history = history;
		this.audit = audit;
		this.accessLog = accessLog;
		this.events = events;
		this.clock = clock;
	}

	// Reads

	/**
	 * A meet-and-greet, with its staff notes when {@code withNotes}: the caller holds
	 * {@link SafeguardingPermissions#VIEW_NOTES}, and the read is written to the access log first
	 * (503 {@code access-log-unavailable}, with nothing shown, when it cannot be).
	 * @throws SafeguardingNotFoundException if the market has no such meet-and-greet
	 */
	@Transactional
	public MeetAndGreetView get(Actor staff, UUID meetAndGreetId, boolean withNotes) {
		MarketScope.require();
		MeetAndGreetEntity found = load(meetAndGreetId);
		if (withNotes) {
			this.accessLog.record(SensitiveDetailsAccess.byStaff(staffId(staff),
					SafeguardingPermissions.VIEW_NOTES.code(), found.getCustomerId(), MeetAndGreetLifecycle.RECORD_TYPE,
					found.id(), List.of(NOTES_SECTION), NOTES_PURPOSE, GET_OPERATION));
		}
		return view(found, withNotes);
	}

	/** Meet-and-greets, newest {@code scheduledStart} first; summaries without history or notes. */
	@Transactional(readOnly = true)
	public MeetAndGreetView.Page list(@Nullable UUID providerId, @Nullable UUID customerId,
			Collection<MeetAndGreetStatus> statuses, @Nullable String cursor, int limit) {
		MarketScope.require();
		int offset = SafeguardingCursor.decode(cursor);
		List<String> codes = statuses.isEmpty() ? List.of(MeetAndGreetStatus.SCHEDULED.name())
				: statuses.stream().map(Enum::name).toList();
		List<MeetAndGreetEntity> found = this.meetAndGreets.findPage(providerId, customerId, statuses.isEmpty(), codes,
				PageRequest.of(0, offset + limit + 1));
		List<MeetAndGreetView> page = found.stream().skip(offset).limit(limit).map(this::summary).toList();
		return new MeetAndGreetView.Page(page,
				(found.size() > offset + limit) ? SafeguardingCursor.encode(offset + limit) : null);
	}

	// Changes

	/**
	 * Schedules a meet-and-greet (SCHEDULED). Idempotent per staff member and key: the same key with
	 * the same input returns the record it created; with other input it is refused.
	 * @throws InvalidSafeguardingInputException 422, see the class documentation and the contract
	 * @throws SafeguardingStateConflictException 409, another open or approved one exists
	 * @throws AccessNotPermittedException 403, after a REVOKED one, for anyone but the officer
	 */
	@Transactional
	public MeetAndGreetView schedule(Actor staff, String idempotencyKey, MeetAndGreetView.Schedule input) {
		UUID marketId = MarketScope.require();
		UUID staffId = staffId(staff);
		String fingerprint = fingerprint(input);
		Optional<MeetAndGreetEntity> repeated = this.meetAndGreets.findByScheduledByAndIdempotencyKey(staffId,
				idempotencyKey);
		if (repeated.isPresent()) {
			if (!repeated.get().getRequestFingerprint().equals(fingerprint)) {
				throw new SafeguardingIdempotencyKeyReusedException();
			}
			return view(repeated.get(), false);
		}
		Instant now = this.clock.instant();
		checkNote(input.note(), "/note");
		checkTimes(input.scheduledStart(), input.scheduledEnd(), now);
		if (this.providers.find(input.providerId()).isEmpty()) {
			throw invalid("The provider is not known in the market.", "/providerId", "provider_unknown");
		}
		Household household = household(input.requestId(), input.agreementId());
		ServiceView service = household.service();
		if (this.clearances.setFor(service)
			.map(set -> set.ofKind(SafeguardingRequirementKind.MEET_AND_GREET).isEmpty())
			.orElse(true)) {
			throw invalid("The service needs no meet-and-greet.", "/context", "meet_and_greet_not_required");
		}
		if (!this.clearances.clearedBeforeMeetAndGreet(input.providerId(), service)) {
			throw invalid("The provider does not meet the safeguarding requirements for this service.", "/providerId",
					"provider_not_cleared");
		}
		List<MeetAndGreetEntity> earlier = this.meetAndGreets.findForHousehold(household.customerId(),
				service.categoryCode(), List.of(input.providerId()), union(OPEN_OR_APPROVED, REVOKED, COUNTED));
		if (earlier.stream().anyMatch(found -> OPEN_OR_APPROVED.contains(found.getStatus()))) {
			throw new SafeguardingStateConflictException();
		}
		if (earlier.stream().anyMatch(found -> REVOKED.contains(found.getStatus()))
				&& !this.permissions.has(SafeguardingPermissions.APPROVE)) {
			throw new AccessNotPermittedException();
		}
		boolean counted = earlier.stream().anyMatch(MeetAndGreetService::countsInPerson);
		checkMode(input.mode(), household.forPlacement(), service.categoryCode(), counted);
		MeetAndGreetEntity created = new MeetAndGreetEntity(input.providerId(), household.customerId(), service.code(),
				service.categoryCode(), input.requestId(), input.agreementId(), household.forPlacement(),
				MeetAndGreetStatus.SCHEDULED.name(), input.mode().name(), input.scheduledStart(), input.scheduledEnd(),
				staffId, now, idempotencyKey, fingerprint);
		created = saveChecked(created);
		this.history.recordTransition(StatusChange.created(MeetAndGreetLifecycle.RECORD_TYPE, created.id(), marketId,
				MeetAndGreetStatus.SCHEDULED, MeetAndGreetLifecycle.SCHEDULED_EVENT, staff, SOURCE, null, now));
		note(created.id(), SafeguardingStaffNoteKind.SCHEDULING, input.note(), staffId, now);
		return view(created, false);
	}

	/** Moves a SCHEDULED meet-and-greet (SCHEDULED to SCHEDULED). */
	@Transactional
	public MeetAndGreetView reschedule(Actor staff, UUID meetAndGreetId, long lockVersion, MeetAndGreetMode mode,
			Instant scheduledStart, Instant scheduledEnd, @Nullable String note) {
		MarketScope.require();
		MeetAndGreetEntity found = loadAt(meetAndGreetId, lockVersion);
		Instant now = this.clock.instant();
		checkNote(note, "/note");
		TransitionResult<MeetAndGreetStatus, Event> result = apply(found, Event.RESCHEDULE, staff, true);
		checkTimes(scheduledStart, scheduledEnd, now);
		checkMode(mode, forPlacementNow(found), found.getCategoryCode(), counted(found));
		found.reschedule(mode.name(), scheduledStart, scheduledEnd);
		record(found, result, staff, null, now);
		note(found.id(), SafeguardingStaffNoteKind.RESCHEDULING, note, staffId(staff), now);
		return view(this.meetAndGreets.saveAndFlush(found), false);
	}

	/**
	 * Records how a SCHEDULED meet-and-greet went: SUITABLE to AWAITING_APPROVAL (it counts only once
	 * the officer approves it), NOT_SUITABLE to NOT_SUITABLE.
	 */
	@Transactional
	public MeetAndGreetView recordOutcome(Actor staff, UUID meetAndGreetId, long lockVersion, MeetAndGreetResult outcome,
			Instant heldAt, MeetAndGreetMode mode, UUID conductedBy, @Nullable String note) {
		MarketScope.require();
		MeetAndGreetEntity found = loadAt(meetAndGreetId, lockVersion);
		Instant now = this.clock.instant();
		checkNote(note, "/note");
		Event event = (outcome == MeetAndGreetResult.SUITABLE) ? Event.RECORD_SUITABLE : Event.RECORD_NOT_SUITABLE;
		TransitionResult<MeetAndGreetStatus, Event> result = apply(found, event, staff, true);
		if (heldAt.isBefore(found.getScheduledStart())) {
			throw invalid("It cannot have been held before its scheduled start.", "/heldAt", "too_early");
		}
		if (heldAt.isAfter(now)) {
			throw invalid("It cannot have been held in the future.", "/heldAt", "in_future");
		}
		if (outcome == MeetAndGreetResult.SUITABLE) {
			checkMode(mode, forPlacementNow(found), found.getCategoryCode(), counted(found));
			if (!stillCleared(found)) {
				throw invalid("The provider does not meet the safeguarding requirements for this service.",
						"/providerId", "provider_not_cleared");
			}
		}
		found.recordOutcome(result.to().name(), outcome.name(), heldAt, mode.name(), conductedBy, staffId(staff), now);
		record(found, result, staff, null, now);
		note(found.id(), SafeguardingStaffNoteKind.OUTCOME, note, staffId(staff), now);
		return view(this.meetAndGreets.saveAndFlush(found), false);
	}

	/**
	 * The safeguarding officer's decision on a meet-and-greet AWAITING_APPROVAL. The caller holds
	 * {@link SafeguardingPermissions#APPROVE} (checked by the web layer); here: never the staff member
	 * who recorded the outcome and never the one who conducted it (403, Q6(a)).
	 */
	@Transactional
	public MeetAndGreetView decide(Actor staff, UUID meetAndGreetId, long lockVersion, SafeguardingDecision decision,
			@Nullable String note) {
		UUID marketId = MarketScope.require();
		MeetAndGreetEntity found = loadAt(meetAndGreetId, lockVersion);
		Instant now = this.clock.instant();
		checkNote(note, "/note");
		UUID staffId = staffId(staff);
		boolean apart = deciderApart(found, staffId);
		if (MeetAndGreetStatus.AWAITING_APPROVAL.name().equals(found.getStatus()) && !apart) {
			throw new AccessNotPermittedException();
		}
		Event event = (decision == SafeguardingDecision.APPROVE) ? Event.APPROVE : Event.REJECT;
		TransitionResult<MeetAndGreetStatus, Event> result = apply(found, event, staff, apart);
		found.decide(result.to().name(), decision.name(), staffId, now);
		record(found, result, staff, null, now);
		boolean noteGiven = note(found.id(), SafeguardingStaffNoteKind.DECISION, note, staffId, now);
		this.meetAndGreets.saveAndFlush(found);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("decision", decision.name());
		details.put("noteGiven", noteGiven);
		this.audit.append(new AuditRecord(staff, DECIDED_ACTION, MeetAndGreetLifecycle.RECORD_TYPE,
				found.id().toString(), marketId, details));
		return view(found, false);
	}

	/** Cancels a SCHEDULED meet-and-greet with a reason code (any but SYSTEM_CONTEXT_ENDED). */
	@Transactional
	public MeetAndGreetView cancel(Actor staff, UUID meetAndGreetId, long lockVersion,
			MeetAndGreetCancellationReason reason, @Nullable String note) {
		MarketScope.require();
		if (reason == MeetAndGreetCancellationReason.SYSTEM_CONTEXT_ENDED) {
			throw invalid("This reason is the system's only.", "/reasonCode", "invalid");
		}
		MeetAndGreetEntity found = loadAt(meetAndGreetId, lockVersion);
		Instant now = this.clock.instant();
		checkNote(note, "/note");
		TransitionResult<MeetAndGreetStatus, Event> result = apply(found, Event.CANCEL, staff, true);
		found.cancel(result.to().name(), reason.name(), staffId(staff), now);
		record(found, result, staff, reason.name(), now);
		note(found.id(), SafeguardingStaffNoteKind.CANCELLATION, note, staffId(staff), now);
		return view(this.meetAndGreets.saveAndFlush(found), false);
	}

	/**
	 * Revokes an APPROVED meet-and-greet (the officer, checked by the web layer): from now the
	 * provider's MEET_AND_GREET requirement with this household and category is not met, so the
	 * assignment module blocks new work and flags ACCEPTED work (Q9), read from stored data.
	 */
	@Transactional
	public MeetAndGreetView revoke(Actor staff, UUID meetAndGreetId, long lockVersion,
			MeetAndGreetRevocationReason reason, @Nullable String note) {
		UUID marketId = MarketScope.require();
		MeetAndGreetEntity found = loadAt(meetAndGreetId, lockVersion);
		Instant now = this.clock.instant();
		checkNote(note, "/note");
		TransitionResult<MeetAndGreetStatus, Event> result = apply(found, Event.REVOKE, staff, true);
		found.revoke(result.to().name(), reason.name(), staffId(staff), now);
		record(found, result, staff, reason.name(), now);
		boolean noteGiven = note(found.id(), SafeguardingStaffNoteKind.REVOCATION, note, staffId(staff), now);
		this.meetAndGreets.saveAndFlush(found);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("reasonCode", reason.name());
		details.put("noteGiven", noteGiven);
		this.audit.append(new AuditRecord(staff, REVOKED_ACTION, MeetAndGreetLifecycle.RECORD_TYPE,
				found.id().toString(), marketId, details));
		return view(found, false);
	}

	// Helpers

	private TransitionResult<MeetAndGreetStatus, Event> apply(MeetAndGreetEntity found, Event event, Actor actor,
			boolean deciderApart) {
		try {
			return MeetAndGreetLifecycle.TABLE.apply(MeetAndGreetStatus.valueOf(found.getStatus()), event, actor,
					new MeetAndGreetLifecycle.Context(deciderApart));
		}
		catch (TransitionRejectedException rejection) {
			throw new SafeguardingStateConflictException();
		}
	}

	private void record(MeetAndGreetEntity found, TransitionResult<MeetAndGreetStatus, Event> result, Actor actor,
			@Nullable String reasonCode, Instant now) {
		UUID marketId = MarketScope.require();
		this.history.recordTransition(MeetAndGreetLifecycle.RECORD_TYPE, found.id(), marketId, result, SOURCE,
				reasonCode, now);
		// Delivered after commit (assignment releases a revoked provider's later work with the household).
		this.events.publishEvent(new MeetAndGreetStatusChanged(UuidV7.next(), marketId, found.id(),
				found.getProviderId(), found.getCustomerId(), found.getCategoryCode(), result.from().name(),
				result.to().name()));
	}

	/** Q6(a): the decider neither recorded the outcome nor conducted the meet-and-greet. */
	static boolean deciderApart(MeetAndGreetEntity found, UUID staffId) {
		return apart(found.getRecordedBy(), found.getConductedBy(), staffId);
	}

	static boolean apart(@Nullable UUID recordedBy, @Nullable UUID conductedBy, UUID staffId) {
		return !staffId.equals(recordedBy) && !staffId.equals(conductedBy);
	}

	private boolean stillCleared(MeetAndGreetEntity found) {
		try {
			return this.clearances.clearedBeforeMeetAndGreet(found.getProviderId(),
					this.catalogue.getActiveService(found.getServiceCode()));
		}
		catch (ServiceNotFoundException ex) {
			return false;
		}
	}

	/** Whether the provider already has a counted meet-and-greet with the household in the category. */
	private boolean counted(MeetAndGreetEntity found) {
		return this.meetAndGreets
			.findForHousehold(found.getCustomerId(), found.getCategoryCode(), List.of(found.getProviderId()), COUNTED)
			.stream()
			.anyMatch(MeetAndGreetService::countsInPerson);
	}

	/** An APPROVED or EXPIRED in-person one: what makes a later one for a placement not the first. */
	private static boolean countsInPerson(MeetAndGreetEntity found) {
		return COUNTED.contains(found.getStatus()) && MeetAndGreetMode.IN_PERSON.name().equals(found.getMode());
	}

	/**
	 * Whether the meet-and-greet is for a placement now: read again from its request or agreement
	 * (a request's model can change after scheduling), the recorded flag only when the request is
	 * no longer found.
	 */
	private boolean forPlacementNow(MeetAndGreetEntity found) {
		UUID requestId = found.getRequestId();
		if (requestId != null) {
			return this.requests.findSummary(requestId)
				.map(request -> request.model() == ServiceModel.PLACEMENT)
				.orElse(found.isForPlacement());
		}
		UUID agreementId = found.getAgreementId();
		return (agreementId != null) ? this.agreements.get(agreementId).kind() == AgreementKind.PLACEMENT
				: found.isForPlacement();
	}

	/** Q6 (owner decision): the first meet-and-greet for a placement in a listed category is in person. */
	private void checkMode(MeetAndGreetMode mode, boolean forPlacement, String categoryCode, boolean counted) {
		List<String> listed = this.requirements.current()
			.map(SafeguardingRequirementsView::inPersonFirstPlacementCategoryCodes)
			.orElse(null);
		if (mode != MeetAndGreetMode.IN_PERSON && inPersonRequired(forPlacement, categoryCode, counted, listed)) {
			throw invalid("The first meet-and-greet for this placement is in person.", "/mode", "in_person_required");
		}
	}

	/**
	 * Whether the meet-and-greet must be in person: the first one (none counted yet) for a placement
	 * in a listed category. Without configuration ({@code listedCategories} null) every first one for
	 * a placement is (fail closed).
	 */
	static boolean inPersonRequired(boolean forPlacement, String categoryCode, boolean counted,
			@Nullable List<String> listedCategories) {
		return forPlacement && !counted && (listedCategories == null || listedCategories.contains(categoryCode));
	}

	private static void checkTimes(Instant start, Instant end, Instant now) {
		if (start.isBefore(now)) {
			throw invalid("The meet-and-greet cannot start in the past.", "/scheduledStart", "in_past");
		}
		if (!end.isAfter(start)) {
			throw invalid("The meet-and-greet must end after it starts.", "/scheduledEnd", "ends_before_start");
		}
	}

	/** A note of only spaces, or with a NUL character, is refused (support.yaml STAFF NOTES). */
	static void checkNote(@Nullable String note, String pointer) {
		if (note != null && (note.isBlank() || note.indexOf('\u0000') >= 0)) {
			throw invalid("The note is not valid.", pointer, "invalid");
		}
	}

	private boolean note(UUID recordId, SafeguardingStaffNoteKind kind, @Nullable String text, UUID staffId,
			Instant now) {
		if (text == null) {
			return false;
		}
		this.notes.save(new SafeguardingStaffNoteEntity(MeetAndGreetLifecycle.RECORD_TYPE, recordId, kind.name(), text,
				staffId, now));
		return true;
	}

	/** The household, service and placement flag of the request or agreement (Q5). */
	private Household household(@Nullable UUID requestId, @Nullable UUID agreementId) {
		if ((requestId == null) == (agreementId == null)) {
			throw new SafeguardingBadRequestException("Exactly one of requestId and agreementId");
		}
		if (requestId != null) {
			RequestSummaryView request = this.requests.findSummary(requestId)
				.filter(found -> !CLOSED_REQUESTS.contains(found.status()))
				.orElseThrow(() -> invalid("No open request with this ID.", "/context/requestId", "context_unknown"));
			return new Household(request.customerId(), activeService(request.serviceCode(), "/context/requestId"),
					request.model() == ServiceModel.PLACEMENT);
		}
		UUID id = Objects.requireNonNull(agreementId);
		AgreementView agreement;
		try {
			agreement = this.agreements.get(id);
		}
		catch (AgreementNotFoundException ex) {
			throw invalid("No open agreement with this ID.", "/context/agreementId", "context_unknown");
		}
		if (agreement.status().isTerminal()) {
			throw invalid("No open agreement with this ID.", "/context/agreementId", "context_unknown");
		}
		String serviceCode = this.agreements.agreedService(id)
			.orElseThrow(() -> invalid("No open agreement with this ID.", "/context/agreementId", "context_unknown"))
			.serviceCode();
		return new Household(agreement.recipientCustomerId(), activeService(serviceCode, "/context/agreementId"),
				agreement.kind() == AgreementKind.PLACEMENT);
	}

	private ServiceView activeService(String serviceCode, String pointer) {
		try {
			return this.catalogue.getActiveService(serviceCode);
		}
		catch (ServiceNotFoundException ex) {
			throw invalid("The service of this record is not active.", pointer, "context_unknown");
		}
	}

	private record Household(UUID customerId, ServiceView service, boolean forPlacement) {

	}

	private MeetAndGreetEntity load(UUID meetAndGreetId) {
		return this.meetAndGreets.findById(meetAndGreetId).orElseThrow(SafeguardingNotFoundException::new);
	}

	private MeetAndGreetEntity loadAt(UUID meetAndGreetId, long lockVersion) {
		MeetAndGreetEntity found = load(meetAndGreetId);
		if (found.getVersion() != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(MeetAndGreetEntity.class, meetAndGreetId);
		}
		return found;
	}

	/**
	 * Saves and flushes the new record, answering a concurrent insert of an open or approved one for
	 * the same provider, household and category (the partial unique indexes) with 409, and a
	 * concurrent request with the same Idempotency-Key with 409 in-progress.
	 */
	private MeetAndGreetEntity saveChecked(MeetAndGreetEntity created) {
		try {
			return this.meetAndGreets.saveAndFlush(created);
		}
		catch (DataIntegrityViolationException ex) {
			if (violates(ex, IDEMPOTENCY_CONSTRAINT)) {
				throw new SafeguardingRequestInProgressException();
			}
			if (violates(ex, OPEN_CONSTRAINT) || violates(ex, APPROVED_CONSTRAINT)) {
				throw new SafeguardingStateConflictException();
			}
			throw ex;
		}
	}

	private static boolean violates(Throwable failure, String constraint) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation
					&& constraint.equalsIgnoreCase(violation.getConstraintName())) {
				return true;
			}
		}
		return false;
	}

	/** A SHA-256 of the input's fields but the note, which is free text and never kept outside its note. */
	private static String fingerprint(MeetAndGreetView.Schedule input) {
		String canonical = String.join("|", input.providerId().toString(), String.valueOf(input.requestId()),
				String.valueOf(input.agreementId()), input.mode().name(), input.scheduledStart().toString(),
				input.scheduledEnd().toString());
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static UUID staffId(Actor staff) {
		if (staff.type() != ActorType.STAFF) {
			throw new AccessNotPermittedException();
		}
		return UUID.fromString(staff.id());
	}

	private static InvalidSafeguardingInputException invalid(String detail, String pointer, String code) {
		return new InvalidSafeguardingInputException(detail, pointer, code);
	}

	@SafeVarargs
	private static Set<String> union(Set<String>... sets) {
		java.util.HashSet<String> all = new java.util.HashSet<>();
		for (Set<String> set : sets) {
			all.addAll(set);
		}
		return all;
	}

	// Views

	private MeetAndGreetView summary(MeetAndGreetEntity found) {
		return build(found, List.of(), List.of(), false);
	}

	private MeetAndGreetView view(MeetAndGreetEntity found, boolean withNotes) {
		List<SafeguardingStaffNoteEntity> recordNotes = this.notes
			.findByRecordTypeAndRecordIdOrderByWrittenAtAscIdAsc(MeetAndGreetLifecycle.RECORD_TYPE, found.id());
		List<StatusHistoryEntry> timeline = this.history.timeline(MarketScope.require(),
				MeetAndGreetLifecycle.RECORD_TYPE, found.id());
		return build(found, recordNotes, timeline, withNotes);
	}

	private static MeetAndGreetView build(MeetAndGreetEntity found, List<SafeguardingStaffNoteEntity> recordNotes,
			List<StatusHistoryEntry> timeline, boolean withNotes) {
		MeetAndGreetView.Outcome outcome = (found.getResult() == null) ? null
				: new MeetAndGreetView.Outcome(MeetAndGreetResult.valueOf(found.getResult()),
						Objects.requireNonNull(found.getHeldAt()), MeetAndGreetMode.valueOf(found.getMode()),
						Objects.requireNonNull(found.getConductedBy()),
						new MeetAndGreetView.StaffAction(Objects.requireNonNull(found.getRecordedBy()),
								Objects.requireNonNull(found.getRecordedAt()),
								latestNote(recordNotes, SafeguardingStaffNoteKind.OUTCOME)));
		MeetAndGreetView.Decision decision = (found.getDecision() == null) ? null
				: new MeetAndGreetView.Decision(SafeguardingDecision.valueOf(found.getDecision()),
						new MeetAndGreetView.StaffAction(Objects.requireNonNull(found.getDecidedBy()),
								Objects.requireNonNull(found.getDecidedAt()),
								latestNote(recordNotes, SafeguardingStaffNoteKind.DECISION)));
		MeetAndGreetView.Cancellation cancellation = (found.getCancellationReason() == null) ? null
				: new MeetAndGreetView.Cancellation(
						MeetAndGreetCancellationReason.valueOf(found.getCancellationReason()),
						Objects.requireNonNull(found.getCancelledAt()), found.getCancelledBy(),
						latestNote(recordNotes, SafeguardingStaffNoteKind.CANCELLATION));
		MeetAndGreetView.Revocation revocation = (found.getRevocationReason() == null) ? null
				: new MeetAndGreetView.Revocation(MeetAndGreetRevocationReason.valueOf(found.getRevocationReason()),
						new MeetAndGreetView.StaffAction(Objects.requireNonNull(found.getRevokedBy()),
								Objects.requireNonNull(found.getRevokedAt()),
								latestNote(recordNotes, SafeguardingStaffNoteKind.REVOCATION)));
		List<MeetAndGreetView.StatusChange> changes = timeline.stream().map(MeetAndGreetService::change).toList();
		List<MeetAndGreetView.StaffNote> shown = withNotes
				? recordNotes.stream().map(MeetAndGreetService::staffNote).toList() : null;
		UUID schedulingNote = recordNotes.stream()
			.filter(note -> note.getKind().equals(SafeguardingStaffNoteKind.SCHEDULING.name()))
			.map(SafeguardingStaffNoteEntity::id)
			.findFirst()
			.orElse(null);
		return new MeetAndGreetView(found.id(), MeetAndGreetStatus.valueOf(found.getStatus()), found.getProviderId(),
				found.getCustomerId(), found.getServiceCode(), found.getCategoryCode(), found.getRequestId(),
				found.getAgreementId(), MeetAndGreetMode.valueOf(found.getMode()), found.getScheduledStart(),
				found.getScheduledEnd(),
				new MeetAndGreetView.StaffAction(found.getScheduledBy(), found.getScheduledAt(), schedulingNote),
				outcome, decision, cancellation, revocation, changes, shown,
				Objects.requireNonNull(found.getCreatedAt()), Objects.requireNonNull(found.getUpdatedAt()),
				found.getVersion());
	}

	/** One StatusHistory row as staff see it: codes only, the staff member's ID, or the system. */
	static MeetAndGreetView.StatusChange change(StatusHistoryEntry entry) {
		boolean staff = entry.actor().type() == ActorType.STAFF;
		return new MeetAndGreetView.StatusChange(entry.previousStatus(), entry.newStatus(), staff ? "STAFF" : "SYSTEM",
				staff ? UUID.fromString(entry.actor().id()) : null, entry.reason(), entry.occurredAt());
	}

	static MeetAndGreetView.StaffNote staffNote(SafeguardingStaffNoteEntity note) {
		return new MeetAndGreetView.StaffNote(note.id(), SafeguardingStaffNoteKind.valueOf(note.getKind()),
				note.getText(), note.getStaffId(), note.getWrittenAt());
	}

	static @Nullable UUID latestNote(List<SafeguardingStaffNoteEntity> recordNotes,
			SafeguardingStaffNoteKind kind) {
		UUID latest = null;
		for (SafeguardingStaffNoteEntity note : recordNotes) {
			if (note.getKind().equals(kind.name())) {
				latest = note.id();
			}
		}
		return latest;
	}

}
