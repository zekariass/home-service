package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.assignment.ProviderStandings.Standing;
import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.assignment.persistence.AssignmentQueries.AssignmentRow;
import com.homeservice.api.assignment.persistence.StaffingQueries;
import com.homeservice.api.assignment.persistence.StaffingQueries.RecordRow;
import com.homeservice.api.assignment.persistence.StaffingQueries.SlotRow;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.agreement.ServiceLocationView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The staffing records of occurrences (assignment.yaml RECORDS, TEAM SLOTS, STATUS DOMAINS): an
 * occurrence's team slots with their derived status, current, pending and past assignments and
 * attention codes, and staff's changes to the slots.
 * <p>
 * A slot's status is derived and never stored: ENDED when the occurrence was skipped, rescheduled
 * or cancelled, FILLED with an ACCEPTED assignment, PENDING with a pending one, otherwise OPEN.
 * The attention codes are derived from the current records, never stored: the slot's last
 * assignment (LAST_OFFER_DECLINED, LAST_OFFER_EXPIRED, PROVIDER_WITHDREW, and the cancellations
 * that follow provider and scheduling events: PROVIDER_NOT_ELIGIBLE, PROVIDER_SUSPENDED,
 * OCCURRENCE_RETIMED), the ACCEPTED provider's standing for the service now, for an occurrence that
 * has not begun (PROVIDER_SUSPENDED, PROVIDER_NOT_ELIGIBLE), and the agreement (AGREEMENT_NOT_ACTIVE,
 * AGREEMENT_ENDED). The codes of booking holds, overrides awaiting approval, leave and availability,
 * extensions and automatic runs come with those parts (later P1.C1 parts, P1.C3).
 */
@Service
public class StaffingService {

	private static final Set<OccurrenceStatus> ENDED = Set.of(OccurrenceStatus.SKIPPED, OccurrenceStatus.RESCHEDULED,
			OccurrenceStatus.CANCELLED);

	private static final Set<OccurrenceStatus> SLOT_CHANGES = Set.of(OccurrenceStatus.SCHEDULED,
			OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.EN_ROUTE);

	private static final Set<OccurrenceStatus> HELPER_CHANGES = Set.of(OccurrenceStatus.ARRIVED,
			OccurrenceStatus.IN_PROGRESS);

	/** The statuses of an occurrence that has not begun, whose ACCEPTED provider's standing is shown. */
	private static final Set<OccurrenceStatus> NOT_BEGUN = Set.of(OccurrenceStatus.SCHEDULED,
			OccurrenceStatus.PROVIDER_CONFIRMED);

	private static final Set<AgreementStatus> ASSIGNABLE = Set.of(AgreementStatus.ACTIVE, AgreementStatus.TRIAL,
			AgreementStatus.NOTICE_PERIOD);

	private final StaffingQueries staffing;

	private final AssignmentQueries assignments;

	private final AgreementService agreements;

	private final ProviderDirectory providers;

	private final CandidateSearch search;

	private final MarketSettings markets;

	private final AutomaticRunCoverage automaticRuns;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final ProviderTime time;

	private final ProviderStandings standings;

	private final TransactionTemplate transaction;

	private final TransactionTemplate readOnly;

	private final SafeguardingGate safeguarding;

	StaffingService(StaffingQueries staffing, AssignmentQueries assignments, AgreementService agreements,
			ProviderDirectory providers, CandidateSearch search, MarketSettings markets,
			AutomaticRunCoverage automaticRuns, AuditLog audit, ApplicationEventPublisher events, ProviderTime time,
			ProviderStandings standings, SafeguardingGate safeguarding, PlatformTransactionManager transactionManager) {
		this.standings = standings;
		this.safeguarding = safeguarding;
		this.staffing = staffing;
		this.assignments = assignments;
		this.agreements = agreements;
		this.providers = providers;
		this.search = search;
		this.markets = markets;
		this.automaticRuns = automaticRuns;
		this.audit = audit;
		this.events = events;
		this.time = time;
		this.transaction = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/**
	 * An occurrence's staffing record, for staff views: with every attention code, including the
	 * ACCEPTED providers' standings for the service now (read in this read's transaction, on its one
	 * connection); an open occurrence without a stored one answers its default record (one OPEN LEAD
	 * slot, lockVersion 0).
	 * @throws com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException if the market has no
	 * such occurrence
	 * @throws StaffingNotFoundException if it never had a record and is no longer open
	 */
	public StaffingView get(UUID occurrenceId) {
		return Objects.requireNonNull(this.readOnly.execute(status -> view(occurrenceId, true)));
	}

	/**
	 * {@link #get(UUID)} without the ACCEPTED providers' standings: the same record, whose attention
	 * codes leave out PROVIDER_SUSPENDED and PROVIDER_NOT_ELIGIBLE derived from where an ACCEPTED
	 * provider stands now (those of the slot's past assignments stay). For modules that need only who
	 * is on the team, on every request (fulfilment's visit day): it reads nothing of the provider
	 * module's eligibility.
	 * @throws com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException if the market has no
	 * such occurrence
	 * @throws StaffingNotFoundException if it never had a record and is no longer open
	 */
	public StaffingView getWithoutStandings(UUID occurrenceId) {
		return Objects.requireNonNull(this.readOnly.execute(status -> view(occurrenceId, false)));
	}

	/**
	 * Replaces an occurrence's team slots ({@code replaceAdminStaffingSlots}; TEAM SLOTS, Q3).
	 * @throws OptimisticLockingFailureException if {@code lockVersion} is stale
	 * @throws AutomaticRunActiveException while an automatic run is active on the occurrence
	 * @throws AssignmentStateConflictException if the occurrence's state does not allow the change, or
	 * a slot with a pending or ACCEPTED assignment would be removed or changed
	 * @throws InvalidAssignmentInputException without exactly one LEAD, with too many slots, an
	 * unknown slot or a skill not of the service's category
	 */
	public StaffingView replaceSlots(UUID occurrenceId, StaffingSlotsChange change, UUID staffUserId) {
		try {
			this.transaction.executeWithoutResult(status -> replaceIn(occurrenceId, change, staffUserId));
		}
		catch (PessimisticLockingFailureException ex) {
			throw new OptimisticLockingFailureException("Another request changed the staffing at the same time", ex);
		}
		return get(occurrenceId);
	}

	private void replaceIn(UUID occurrenceId, StaffingSlotsChange change, UUID staffUserId) {
		Instant now = this.time.now();
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		if (this.staffing.find(occurrenceId).isEmpty()) {
			if (!occurrence.status().isOpen()) {
				throw new StaffingNotFoundException(occurrenceId);
			}
			requireVersion(0, change.lockVersion(), occurrenceId);
			this.staffing.insertDefault(occurrenceId, occurrence.agreementId(), now);
		}
		RecordRow record = this.staffing.lock(occurrenceId).orElseThrow();
		requireVersion(record.version(), change.lockVersion(), occurrenceId);
		this.automaticRuns.requireNone(occurrenceId, null);

		List<StaffingSlotsChange.Slot> wanted = change.slots();
		long leads = wanted.stream().filter(slot -> slot.role() == AssignmentRole.LEAD).count();
		if (leads != 1) {
			throw new InvalidAssignmentInputException("A team has exactly one LEAD slot.", "/slots", "one_lead_required");
		}
		if (wanted.size() > this.markets.current().settings().offers().maxTeamSize()) {
			throw new InvalidAssignmentInputException("The team has too many slots.", "/slots", "too_many_slots");
		}
		List<SlotRow> current = this.staffing.slots(occurrenceId);
		Map<UUID, SlotRow> byId = new HashMap<>();
		current.forEach(slot -> byId.put(slot.id(), slot));
		AgreedServiceView agreed = this.agreements.agreedService(occurrence.agreementId()).orElseThrow();
		Set<UUID> kept = new HashSet<>();
		for (int index = 0; index < wanted.size(); index++) {
			StaffingSlotsChange.Slot slot = wanted.get(index);
			if (slot.slotId() != null && (!byId.containsKey(slot.slotId()) || !kept.add(slot.slotId()))) {
				throw new InvalidAssignmentInputException("The occurrence has no such slot.",
						"/slots/" + index + "/slotId", "unknown_slot");
			}
			if (slot.skillCode() != null && !this.search.isSkillOfService(agreed.serviceCode(), slot.skillCode())) {
				throw new InvalidAssignmentInputException("The skill is not one of the service's category.",
						"/slots/" + index + "/skillCode", "unknown_skill");
			}
		}

		Set<UUID> busy = new HashSet<>();
		for (AssignmentRow row : this.assignments.forOccurrence(occurrenceId)) {
			AssignmentStatus status = AssignmentStatus.valueOf(row.status());
			if (status.pending() || status == AssignmentStatus.ACCEPTED) {
				busy.add(row.slotId());
			}
		}
		boolean begun = HELPER_CHANGES.contains(occurrence.status());
		if (!SLOT_CHANGES.contains(occurrence.status()) && !begun) {
			throw new AssignmentStateConflictException();
		}
		List<SlotRow> removed = current.stream().filter(slot -> !kept.contains(slot.id())).toList();
		for (SlotRow slot : removed) {
			// A visit that has begun only gains or changes HELPER slots.
			if (busy.contains(slot.id()) || begun) {
				throw new AssignmentStateConflictException();
			}
		}
		for (StaffingSlotsChange.Slot slot : wanted) {
			if (slot.slotId() == null) {
				if (begun && slot.role() == AssignmentRole.LEAD) {
					throw new AssignmentStateConflictException();
				}
				continue;
			}
			SlotRow existing = byId.get(slot.slotId());
			boolean changed = !existing.role().equals(slot.role().name())
					|| !Objects.equals(existing.skillCode(), slot.skillCode());
			if (changed && (busy.contains(existing.id()) || (begun && (slot.role() == AssignmentRole.LEAD
					|| existing.role().equals(AssignmentRole.LEAD.name()))))) {
				throw new AssignmentStateConflictException();
			}
		}

		// Removals and HELPERs first, then the LEAD, so the one-LEAD index holds at every statement.
		removed.forEach(slot -> this.staffing.removeSlot(slot.id(), now));
		for (int pass = 0; pass < 2; pass++) {
			AssignmentRole role = (pass == 0) ? AssignmentRole.HELPER : AssignmentRole.LEAD;
			for (int index = 0; index < wanted.size(); index++) {
				StaffingSlotsChange.Slot slot = wanted.get(index);
				if (slot.role() != role) {
					continue;
				}
				if (slot.slotId() != null) {
					this.staffing.updateSlot(slot.slotId(), role.name(), slot.skillCode(), index, now);
				}
				else {
					this.staffing.insertSlot(UuidV7.next(), occurrenceId, role.name(), slot.skillCode(), index, now);
				}
			}
		}
		this.staffing.touch(occurrenceId, now);
		UUID marketId = MarketScope.require();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("occurrenceId", occurrenceId.toString());
		details.put("slots", wanted.size());
		details.put("removed", removed.size());
		this.audit.append(new AuditRecord(Actor.staff(staffUserId.toString()), "assignment.replace-slots",
				"assignment.staffing", occurrenceId.toString(), marketId, details));
		UUID lead = this.assignments.forOccurrence(occurrenceId)
			.stream()
			.filter(row -> row.status().equals(AssignmentStatus.ACCEPTED.name())
					&& row.role().equals(AssignmentRole.LEAD.name()))
			.map(AssignmentRow::id)
			.findFirst()
			.orElse(null);
		this.events.publishEvent(new OccurrenceTeamChanged(UuidV7.next(), marketId, occurrenceId, lead));
	}

	private StaffingView view(UUID occurrenceId, boolean withStandings) {
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		Optional<RecordRow> record = this.staffing.find(occurrenceId);
		if (record.isEmpty() && !occurrence.status().isOpen()) {
			throw new StaffingNotFoundException(occurrenceId);
		}
		List<SlotRow> slots = record.isPresent() ? this.staffing.slots(occurrenceId)
				: List.of(new SlotRow(occurrenceId, occurrenceId, AssignmentRole.LEAD.name(), null, 0, null,
						occurrence.startsAt()));
		List<AssignmentRow> rows = this.assignments.forOccurrence(occurrenceId);
		Map<UUID, ProviderCandidateView> named = new HashMap<>();
		List<UUID> providerIds = rows.stream().map(AssignmentRow::providerId).distinct().toList();
		if (!providerIds.isEmpty()) {
			this.providers.findByIds(providerIds).forEach(provider -> named.put(provider.id(), provider));
		}
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		AgreedServiceView agreed = this.agreements.agreedService(occurrence.agreementId()).orElseThrow();
		Optional<ServiceLocationView> location = this.agreements.serviceLocation(occurrence.agreementId());
		List<StaffingView.Slot> slotViews = new ArrayList<>();
		Map<UUID, Standing> standings = new HashMap<>();
		if (withStandings && NOT_BEGUN.contains(occurrence.status())) {
			List<UUID> accepted = rows.stream()
				.filter(row -> row.status().equals(AssignmentStatus.ACCEPTED.name()))
				.map(AssignmentRow::providerId)
				.toList();
			accepted.forEach(id -> standings.put(id, standing(named.get(id), agreed)));
			flagUncleared(accepted, agreed, agreement.recipientCustomerId(), agreement.kind() == AgreementKind.PLACEMENT,
					standings);
		}
		for (SlotRow slot : slots) {
			List<AssignmentRow> theirs = rows.stream().filter(row -> row.slotId().equals(slot.id())).toList();
			slotViews.add(slot(slot, theirs, named, occurrence, agreement, standings));
		}
		Instant escalatedAt = record.map(RecordRow::escalatedAt).orElse(null);
		boolean escalated = escalatedAt != null && slotViews.stream()
			.anyMatch(slot -> slot.status() != StaffingSlotStatus.ENDED
					&& (slot.status() != StaffingSlotStatus.FILLED || !slot.attention().isEmpty()));
		return new StaffingView(occurrenceId, occurrence.agreementId(), agreement.reference(), agreement.kind(),
				agreement.status(), agreed.serviceCode(), agreed.variantCode(), agreed.riskTierCode(),
				occurrence.status(), occurrence.startsAt(), occurrence.endsAt(), occurrence.timeZone(),
				location.map(ServiceLocationView::coverageZoneId).orElse(null),
				location.map(ServiceLocationView::pin).orElse(null), slotViews, escalatedAt, escalated,
				record.map(RecordRow::version).orElse(0L));
	}

	/**
	 * An ACCEPTED provider of an enhanced-tier visit who is no longer cleared for its safeguarding
	 * requirements with the household (a check lapsed, a meet-and-greet revoked) stands as NOT_ELIGIBLE:
	 * the slot is flagged PROVIDER_NOT_ELIGIBLE and staff replace them; nothing is cancelled
	 * automatically, and the job's details are withheld ({@link JobDetailsRelease}; support.yaml Q9).
	 * The agreement's recorded tier and the catalogue's current one both decide, as in the candidate
	 * search and the details' release.
	 */
	private void flagUncleared(List<UUID> accepted, AgreedServiceView agreed, UUID household, boolean forPlacement,
			Map<UUID, Standing> standings) {
		if (accepted.isEmpty() || !this.safeguarding.applies(agreed.serviceCode(), agreed.riskTierCode())) {
			return;
		}
		this.safeguarding.verdicts(agreed.serviceCode(), agreed.riskTierCode(), household, forPlacement, accepted).forEach((id, verdict) -> {
			if (verdict != SafeguardingClearanceSource.Verdict.CLEARED && standings.get(id) == Standing.ASSIGNABLE) {
				standings.put(id, Standing.NOT_ELIGIBLE);
			}
		});
	}

	/** The ACCEPTED provider's standing for the service now, fail-closed. */
	private Standing standing(@Nullable ProviderCandidateView provider, AgreedServiceView agreed) {
		return (provider == null) ? Standing.NOT_ELIGIBLE : this.standings.forDisplay(provider, agreed.serviceCode());
	}

	private static StaffingView.Slot slot(SlotRow slot, List<AssignmentRow> theirs,
			Map<UUID, ProviderCandidateView> named, OccurrenceView occurrence, AgreementView agreement,
			Map<UUID, Standing> standings) {
		StaffingView.Summary current = null;
		StaffingView.Summary pending = null;
		List<StaffingView.Summary> past = new ArrayList<>();
		for (AssignmentRow row : theirs) {
			AssignmentStatus status = AssignmentStatus.valueOf(row.status());
			StaffingView.Summary summary = summary(row, named);
			if (status == AssignmentStatus.ACCEPTED) {
				current = summary;
			}
			else if (status.pending()) {
				pending = summary;
			}
			else {
				past.add(summary);
			}
		}
		StaffingSlotStatus status;
		if (ENDED.contains(occurrence.status())) {
			status = StaffingSlotStatus.ENDED;
		}
		else if (current != null) {
			status = StaffingSlotStatus.FILLED;
		}
		else if (pending != null) {
			status = StaffingSlotStatus.PENDING;
		}
		else {
			status = StaffingSlotStatus.OPEN;
		}
		List<StaffingAttention> attention = new ArrayList<>();
		if (occurrence.status().isOpen()) {
			if (status == StaffingSlotStatus.OPEN && !past.isEmpty()) {
				switch (AssignmentStatus.valueOf(past.get(0).status().name())) {
					case DECLINED -> attention.add(StaffingAttention.LAST_OFFER_DECLINED);
					case EXPIRED -> attention.add(StaffingAttention.LAST_OFFER_EXPIRED);
					case RELEASED, CANCELLED -> {
						AssignmentEndReason reason = past.get(0).endReason();
						if (reason != null) {
							switch (reason) {
								case PROVIDER_WITHDREW, PROVIDER_OFFBOARDED ->
									attention.add(StaffingAttention.PROVIDER_WITHDREW);
								// A revocation left it open: staff see why (support.yaml Q9).
								case PROVIDER_NOT_ELIGIBLE, SAFEGUARDING_REVOKED, FIRST_VISIT_REVIEW_OVERDUE ->
									attention.add(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
								case PROVIDER_SUSPENDED -> attention.add(StaffingAttention.PROVIDER_SUSPENDED);
								case OCCURRENCE_RETIMED -> attention.add(StaffingAttention.OCCURRENCE_RETIMED);
								default -> {
								}
							}
						}
					}
					default -> {
					}
				}
			}
			if (status == StaffingSlotStatus.FILLED && current != null) {
				switch (standings.getOrDefault(current.providerId(), Standing.ASSIGNABLE)) {
					case SUSPENDED -> attention.add(StaffingAttention.PROVIDER_SUSPENDED);
					// An OFFBOARDED provider still on a job that has not begun (until the reaction releases
					// them, or kept because its start has passed) is not eligible: the same code as any other
					// ACCEPTED provider who may not do the job. PROVIDER_WITHDREW is the open slot's after.
					case NOT_ELIGIBLE, OFFBOARDED -> attention.add(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
					case ASSIGNABLE -> {
					}
				}
			}
			boolean ended = agreement.status() == AgreementStatus.CANCELLED
					|| agreement.status() == AgreementStatus.COMPLETED;
			if (ended && status == StaffingSlotStatus.FILLED) {
				attention.add(StaffingAttention.AGREEMENT_ENDED);
			}
			else if (!ended && !ASSIGNABLE.contains(agreement.status()) && status != StaffingSlotStatus.FILLED) {
				attention.add(StaffingAttention.AGREEMENT_NOT_ACTIVE);
			}
		}
		return new StaffingView.Slot(slot.id(), AssignmentRole.valueOf(slot.role()), slot.skillCode(), status, current,
				pending, past, attention);
	}

	private static StaffingView.Summary summary(AssignmentRow row, Map<UUID, ProviderCandidateView> named) {
		ProviderCandidateView provider = Objects.requireNonNull(named.get(row.providerId()), "the provider");
		AssignmentQueries.Response response = row.response();
		@Nullable Instant acceptedAt = (row.commitmentId() != null && response != null
				&& response.response().equals(RecordedResponse.ACCEPTED.name())) ? response.recordedAt() : null;
		AssignmentQueries.End end = row.end();
		return new StaffingView.Summary(row.id(), row.providerId(), provider.reference(), provider.firstName(),
				AssignmentStatus.valueOf(row.status()), row.override() != null, row.createdAt(),
				(row.offer() != null) ? row.offer().respondBy() : null, acceptedAt,
				(end != null) ? end.at() : null, (end != null) ? AssignmentEndReason.valueOf(end.reason()) : null,
				row.replacesAssignmentId(), row.version());
	}

	private static void requireVersion(long actual, long expected, UUID occurrenceId) {
		if (actual != expected) {
			throw new OptimisticLockingFailureException(
					"Staffing record " + occurrenceId + " is at version " + actual + ", not " + expected);
		}
	}

}
