package com.homeservice.api.provider;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.LeaveLifecycle.Event;
import com.homeservice.api.provider.ProviderInvalidInputException.InputError;
import com.homeservice.api.provider.persistence.AvailabilityQueries;
import com.homeservice.api.provider.persistence.AvailabilityQueries.LeaveKey;
import com.homeservice.api.provider.persistence.LeaveRequestEntity;
import com.homeservice.api.provider.persistence.LeaveRequestRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderRepository;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * Leave requests (Design §7.2 "days off and leave requests"; provider.yaml "Leave request", Q13):
 * whole local days in the provider's time zone, REQUESTED by the provider or by staff on their
 * behalf, then approved, declined or cancelled. APPROVED leave makes its days unavailable in the
 * calendar ({@link ProviderAvailabilityQuery}). Every status change goes through
 * {@link LeaveLifecycle#TABLE}. Creating and deciding lock the provider record (without bumping its
 * version), so the overlap check and offboarding never interleave. Works in the caller's market.
 */
@Service
public class ProviderLeaveService {

	/** The queue's default (provider.yaml LeaveStatusFilter). */
	static final EnumSet<LeaveRequestStatus> DEFAULT_QUEUE = EnumSet.of(LeaveRequestStatus.REQUESTED);

	private final LeaveRequestRepository leave;

	private final ProviderRepository providers;

	private final AvailabilityQueries queries;

	private final ProviderRecords records;

	private final LeaveTransitions transitions;

	ProviderLeaveService(LeaveRequestRepository leave, ProviderRepository providers, AvailabilityQueries queries,
			ProviderRecords records, LeaveTransitions transitions) {
		this.leave = leave;
		this.providers = providers;
		this.queries = queries;
		this.records = records;
		this.transitions = transitions;
	}

	/** A page of the provider's leave requests, newest first, in any status unless some are given. */
	@Transactional(readOnly = true)
	public LeaveRequestPage listForProvider(UUID providerId, @Nullable Collection<LeaveRequestStatus> statuses,
			@Nullable String cursor, int limit) {
		this.records.find(providerId);
		List<UUID> ids = this.queries.findLeaveIdsOfProvider(providerId,
				(statuses == null || statuses.isEmpty()) ? null : statuses, decodeIdCursor(cursor), limit + 1);
		boolean more = ids.size() > limit;
		List<UUID> page = more ? ids.subList(0, limit) : ids;
		return new LeaveRequestPage(views(page), more ? encodeIdCursor(page.getLast()) : null);
	}

	/** The market's leave queue, REQUESTED by default, the soonest {@code startsOn} first. */
	@Transactional(readOnly = true)
	public LeaveRequestPage queue(@Nullable Collection<LeaveRequestStatus> statuses, @Nullable String cursor,
			int limit) {
		Collection<LeaveRequestStatus> shown = (statuses == null || statuses.isEmpty()) ? DEFAULT_QUEUE : statuses;
		List<LeaveKey> keys = this.queries.findLeaveQueue(shown, decodeQueueCursor(cursor), limit + 1);
		boolean more = keys.size() > limit;
		List<LeaveKey> page = more ? keys.subList(0, limit) : keys;
		return new LeaveRequestPage(views(page.stream().map(LeaveKey::id).toList()),
				more ? encodeQueueCursor(page.getLast()) : null);
	}

	/** One leave request. */
	@Transactional(readOnly = true)
	public LeaveRequestView get(UUID leaveRequestId) {
		return view(find(leaveRequestId));
	}

	/**
	 * A new request, REQUESTED, for an ACTIVE or SUSPENDED provider (409 otherwise), by the
	 * provider or by staff recording the provider's request.
	 * @throws ProviderInvalidInputException {@code ends_before_start}, {@code starts_on_passed} or
	 * {@code leave_overlaps} (another REQUESTED or APPROVED leave shares a day)
	 */
	@Transactional
	public LeaveRequestView create(UUID providerId, LocalDate startsOn, LocalDate endsOn, @Nullable String note,
			Actor actor) {
		ProviderEntity provider = this.records.lock(providerId);
		if (provider.getStatus() != ProviderStatus.ACTIVE && provider.getStatus() != ProviderStatus.SUSPENDED) {
			throw new ProviderStateConflictException("Leave is for active or suspended providers, not " + provider.getStatus());
		}
		List<InputError> errors = new ArrayList<>();
		if (endsOn.isBefore(startsOn)) {
			errors.add(new InputError("/endsOn", "ends_before_start"));
		}
		if (startsOn.isBefore(this.transitions.today(provider))) {
			errors.add(new InputError("/startsOn", "starts_on_passed"));
		}
		if (errors.isEmpty() && !this.leave
			.findOverlapping(providerId, EnumSet.of(LeaveRequestStatus.REQUESTED, LeaveRequestStatus.APPROVED), startsOn,
					endsOn)
			.isEmpty()) {
			errors.add(new InputError("/startsOn", "leave_overlaps"));
		}
		ProviderService.throwIfAny(errors);
		LeaveRequestEntity request = this.leave.saveAndFlush(new LeaveRequestEntity(providerId, startsOn, endsOn, note,
				ProviderActor.of(actor), this.records.now()));
		this.records.recordCreated(LeaveLifecycle.RECORD_TYPE, request.id(), LeaveRequestStatus.REQUESTED, "create",
				actor, ProviderRecords.sourceOf(actor), null);
		return view(request);
	}

	/**
	 * REQUESTED to APPROVED, by staff, while {@code startsOn} has not passed (409 otherwise): the
	 * days become unavailable. Committed work in the period is not released (Q13; assignment
	 * decides on {@link ProviderAvailabilityChanged}).
	 */
	@Transactional
	public LeaveRequestView approve(UUID leaveRequestId, long lockVersion, @Nullable String note,
			@Nullable String messageToProvider, Actor actor) {
		return decide(leaveRequestId, lockVersion, Event.APPROVE, note, messageToProvider, actor);
	}

	/** REQUESTED to DECLINED, by staff, with the message the provider is told. */
	@Transactional
	public LeaveRequestView decline(UUID leaveRequestId, long lockVersion, @Nullable String note,
			String messageToProvider, Actor actor) {
		return decide(leaveRequestId, lockVersion, Event.DECLINE, note, messageToProvider, actor);
	}

	/**
	 * To CANCELLED: from REQUESTED; from APPROVED before {@code startsOn} (the provider: on
	 * {@code startsOn} the leave has started), or until {@code endsOn} has passed (staff). 409
	 * otherwise.
	 */
	@Transactional
	public LeaveRequestView cancel(UUID leaveRequestId, long lockVersion, @Nullable String note,
			@Nullable String messageToProvider, Actor actor) {
		LeaveRequestEntity request = find(leaveRequestId);
		ProviderEntity provider = this.records.lock(request.getProviderId());
		boolean started = !request.getStartsOn().isAfter(this.transitions.today(provider));
		Event event = (actor.type() == ActorType.STAFF && request.getStatus() == LeaveRequestStatus.APPROVED && started)
				? Event.CANCEL_STARTED : Event.CANCEL;
		return decide(request, provider, lockVersion, event, note, messageToProvider, actor);
	}

	private LeaveRequestView decide(UUID leaveRequestId, long lockVersion, Event event, @Nullable String note,
			@Nullable String messageToProvider, Actor actor) {
		LeaveRequestEntity request = find(leaveRequestId);
		ProviderEntity provider = this.records.lock(request.getProviderId());
		return decide(request, provider, lockVersion, event, note, messageToProvider, actor);
	}

	private LeaveRequestView decide(LeaveRequestEntity request, ProviderEntity provider, long lockVersion, Event event,
			@Nullable String note, @Nullable String messageToProvider, Actor actor) {
		ProviderRecords.requireVersion(request, lockVersion);
		this.transitions.apply(request, event, actor, LeaveTransitions.context(request, this.transitions.today(provider)),
				note, messageToProvider);
		this.leave.flush();
		return view(request, provider);
	}

	LeaveRequestEntity find(UUID leaveRequestId) {
		return this.leave.findById(leaveRequestId).orElseThrow(() -> new LeaveRequestNotFoundException(leaveRequestId));
	}

	// Views

	private LeaveRequestView view(LeaveRequestEntity request) {
		return view(request, this.records.find(request.getProviderId()));
	}

	private static LeaveRequestView view(LeaveRequestEntity request, ProviderEntity provider) {
		return new LeaveRequestView(request.id(), request.getProviderId(), provider.getReference(), request.getStartsOn(),
				request.getEndsOn(), request.getStatus(), request.getNote(), request.getRequestedBy(),
				request.getRequestedAt(), request.getDecidedBy(), request.getDecidedAt(), request.getDecisionNote(),
				request.getMessageToProvider(), request.getVersion());
	}

	private List<LeaveRequestView> views(List<UUID> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		Map<UUID, LeaveRequestEntity> byId = this.leave.findByIdIn(ids)
			.stream()
			.collect(Collectors.toMap(LeaveRequestEntity::id, Function.identity()));
		Map<UUID, ProviderEntity> owners = this.providers
			.findAllById(byId.values().stream().map(LeaveRequestEntity::getProviderId).distinct().toList())
			.stream()
			.collect(Collectors.toMap(ProviderEntity::id, Function.identity()));
		return ids.stream()
			.map(byId::get)
			.filter(Objects::nonNull)
			.map(request -> view(request, ProviderRecords.required(owners.get(request.getProviderId()))))
			.toList();
	}

	// Cursors: opaque, IDs and dates only

	static String encodeIdCursor(UUID lastId) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(lastId.toString().getBytes(StandardCharsets.UTF_8));
	}

	static @Nullable UUID decodeIdCursor(@Nullable String cursor) {
		return ProviderService.decodeCursor(cursor);
	}

	static String encodeQueueCursor(LeaveKey key) {
		String raw = key.startsOn() + "|" + key.id();
		return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
	}

	static @Nullable LeaveKey decodeQueueCursor(@Nullable String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}
		try {
			String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			int bar = raw.indexOf('|');
			if (bar < 0) {
				throw new InvalidCursorException();
			}
			return new LeaveKey(UUID.fromString(raw.substring(bar + 1)), LocalDate.parse(raw.substring(0, bar)));
		}
		catch (IllegalArgumentException | java.time.format.DateTimeParseException ex) {
			throw new InvalidCursorException();
		}
	}

}
