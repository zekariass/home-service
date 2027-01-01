package com.homeservice.api.assignment;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.assignment.ProviderStandings.Standing;
import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.assignment.persistence.AssignmentQueries.AssignmentRow;
import com.homeservice.api.assignment.persistence.AssignmentQueries.End;
import com.homeservice.api.assignment.persistence.LockWaits;
import com.homeservice.api.assignment.persistence.StaffingQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.BlockRow;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * What assignment does when another module's records change (assignment.yaml COMMITTED WORK WHEN
 * THE PROVIDER OR THEIR TIME CHANGES, OCCURRENCE CHANGES; Q7, Q18): the work of the listeners in
 * {@link ProviderListeners} and {@link SchedulingListeners}, each in the listener's transaction, in
 * the event's market, recorded there with ProcessedEvents.
 * <p>
 * Every reaction decides on the records as they are now, never on the event's payload: it reads
 * them without locks, then takes the locks in the CONCURRENCY order and checks under them that each
 * assignment is still in the status it read and, for a release, that the occurrence has not begun,
 * leaving whatever has moved on. The provider's standing and the agreement's status are not read
 * again under the locks: a later change of either publishes another event, whose reaction decides
 * on the records as they are then. So any number of deliveries of any number of events, in any
 * order, end in the same state, and a late event never ends work made after it.
 * <p>
 * The order: (0) the timers of the assignments it ends, cancelled in ascending assignment ID order;
 * (1) the staffing records, in ascending occurrence ID order; (2) the assignments, in ascending ID
 * order; (3) the providers' work locks, in ascending ID order; (4) their holds and commitments;
 * (5) the occurrence rows, in ascending ID order, only for a release that the occurrence's status
 * decides; (6) the assignments' StatusHistory. A hold's StatusHistory row is written with the hold
 * in (4), before (5): it waits for nothing, because every transition of a hold is made under its
 * provider's work lock (3), which the reaction holds. No reaction waits for a lock longer than
 * {@link #LOCK_WAIT}: a request that cancels the same timers, or holds the same record, makes the
 * reaction fail with a {@link org.springframework.dao.CannotAcquireLockException}, and the listener
 * is delivered again later (shared.events). A deadlock or a changed row fails it the same way.
 */
@Component
class AssignmentReactions {

	/**
	 * How long a reaction waits for one lock before it gives up and is retried. An engineering value,
	 * not a business rule: short, so a reaction never holds a request up, and long enough for a short
	 * request on the same rows to finish without a retry.
	 */
	static final Duration LOCK_WAIT = Duration.ofMillis(500);

	static final String SOURCE = "event";

	private final AssignmentService service;

	private final AssignmentQueries assignments;

	private final StaffingQueries staffing;

	private final TimeBlockQueries blocks;

	private final ProviderTime time;

	private final ProviderStandings standings;

	private final AgreementService agreements;

	private final Timers timers;

	private final LockWaits lockWaits;

	private final ApplicationEventPublisher events;

	private final LeadStatus lead;

	private final SafeguardingGate safeguarding;

	private final TransactionTemplate transaction;

	AssignmentReactions(AssignmentService service, AssignmentQueries assignments, StaffingQueries staffing,
			TimeBlockQueries blocks, ProviderTime time, ProviderStandings standings, AgreementService agreements,
			Timers timers, LockWaits lockWaits, ApplicationEventPublisher events, LeadStatus lead,
			SafeguardingGate safeguarding, PlatformTransactionManager transactionManager) {
		this.service = service;
		this.assignments = assignments;
		this.staffing = staffing;
		this.blocks = blocks;
		this.time = time;
		this.standings = standings;
		this.agreements = agreements;
		this.timers = timers;
		this.lockWaits = lockWaits;
		this.events = events;
		this.lead = lead;
		this.safeguarding = safeguarding;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/** One assignment a reaction ends, and how. */
	private record Ending(AssignmentRow seen, AssignmentEvent event, AssignmentEndReason reason) {

		boolean release() {
			return AssignmentStatus.valueOf(this.seen.status()) == AssignmentStatus.ACCEPTED;
		}

	}

	// ---- Provider changes ----

	/**
	 * The provider's eligibility, status or category activations may have changed: re-checks every
	 * pending assignment of theirs against the provider's standing for its service now. Pending work
	 * with a blocker now is CANCELLED [system] with PROVIDER_OFFBOARDED, PROVIDER_SUSPENDED or
	 * PROVIDER_NOT_ELIGIBLE, its hold RELEASED. ACCEPTED work is never released silently: it stays,
	 * and its slot shows PROVIDER_SUSPENDED or PROVIDER_NOT_ELIGIBLE, derived from the provider's
	 * standing whenever it is read ({@link StaffingService}), and the provider loses the job's details
	 * at once ({@link JobDetailsRelease}). Only an OFFBOARDED provider's ACCEPTED work of occurrences
	 * that have not begun (SCHEDULED or PROVIDER_CONFIRMED, before {@code startsAt}) is RELEASED
	 * [system, PROVIDER_OFFBOARDED].
	 * <p>
	 * Decided (owner, 2026-12-31, register C0-C Q7): pending work cancelled, accepted work flagged,
	 * released only at offboarding (the lead rows of the occurrence applied). The escalation of
	 * flagged work comes with the escalation timer and the queue.
	 */
	void providerChanged(UUID providerId) {
		inBoundedTransaction(() -> {
			providerChangedIn(providerId);
		});
	}

	private void providerChangedIn(UUID providerId) {
		Instant now = this.time.now();
		List<String> held = Stream.of(AssignmentStatus.values())
			.filter(AssignmentStatus::holdsSlot)
			.map(AssignmentStatus::name)
			.toList();
		Map<UUID, OccurrenceView> occurrences = new HashMap<>();
		Map<String, Standing> byService = new HashMap<>();
		List<Ending> endings = new ArrayList<>();
		for (AssignmentRow row : this.assignments.forProvider(providerId, held)) {
			OccurrenceView occurrence = occurrences.computeIfAbsent(row.occurrenceId(), this.agreements::occurrence);
			if (!occurrence.status().isOpen()) {
				continue;
			}
			Optional<AgreedServiceView> service = this.agreements.agreedService(occurrence.agreementId());
			Standing standing = service.isEmpty() ? Standing.NOT_ELIGIBLE
					: byService.computeIfAbsent(service.get().serviceCode(),
							code -> this.standings.of(providerId, code));
			AssignmentStatus current = AssignmentStatus.valueOf(row.status());
			if (current.pending() && standing != Standing.ASSIGNABLE) {
				endings.add(new Ending(row, AssignmentEvent.CANCEL, standing.endReason()));
			}
			else if (current == AssignmentStatus.ACCEPTED && standing == Standing.OFFBOARDED
					&& AssignmentService.withdrawable(occurrence, now)) {
				endings.add(new Ending(row, AssignmentEvent.RELEASE, AssignmentEndReason.PROVIDER_OFFBOARDED));
			}
		}
		end(endings, now);
	}

	// ---- Safeguarding ----

	/**
	 * A meet-and-greet of the provider with the household was revoked (support.yaml Q9): every piece of
	 * the provider's work with that household whose visit still needs the safeguarding clearance and
	 * for which the provider is no longer cleared ({@link SafeguardingGate}) ends. Pending work is
	 * CANCELLED and ACCEPTED work of occurrences that have not begun is RELEASED [system,
	 * SAFEGUARDING_REVOKED]; the visits stay, unstaffed, for staff to staff again. Work of occurrences
	 * that have begun stays, flagged PROVIDER_NOT_ELIGIBLE with its details withheld. Decided on the
	 * records as they are now, so a later approval with the household leaves new work alone, and work
	 * with the household in another category that is covered by its own approval stays. Work with the
	 * household that was already uncleared for another reason (another category's approval lapsed)
	 * ends here too, with the reason SAFEGUARDING_REVOKED.
	 * <p>
	 * A step's in-transaction recheck ({@link CandidateSearch#safeguardingNow}) reads the
	 * meet-and-greet without a lock, so a step that read it just before the revocation committed can
	 * still accept in the milliseconds before this reaction reads the assignments; the staffing flag
	 * (PROVIDER_NOT_ELIGIBLE) and the withheld details still apply to such work until staff act.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/122): ACCEPTED work of a visit
	 * already EN_ROUTE (begun) is not released; the provider stays, flagged. Should it be released
	 * too?
	 * <p>
	 * Owner decisions 2027-01-01 (support.yaml Q9; https://github.com/zekariass/home-service/pull/122):
	 * a revocation releases accepted work (built here); a lapse by time is treated like a revocation
	 * ({@link #safeguardingLapsed}, P1.S1-2).
	 */
	void safeguardingRevoked(UUID providerId, UUID customerId) {
		endUncleared(providerId, customerId, null, AssignmentEndReason.SAFEGUARDING_REVOKED);
	}

	/**
	 * A safeguarding check of the provider lapsed by time (support.yaml RE-VERIFICATION LAPSES; owner
	 * decision 2027-01-01: "a clearance that lapses by time is treated like a revocation"): as
	 * {@link #safeguardingRevoked}, with every household, for the provider's work on visits starting
	 * at or after {@code lapsedAt} for which they are no longer cleared. Pending work is CANCELLED and
	 * ACCEPTED work of visits that have not begun is RELEASED [system, SAFEGUARDING_REVOKED]; the visits
	 * stay open for staff to staff again, and nothing else is cancelled. A visit that starts before the
	 * lapse day keeps its provider, flagged PROVIDER_NOT_ELIGIBLE with its details withheld (Q9). A
	 * renewal recorded before this runs leaves the provider cleared, so nothing ends.
	 */
	void safeguardingLapsed(UUID providerId, Instant lapsedAt) {
		endUncleared(providerId, null, lapsedAt, AssignmentEndReason.SAFEGUARDING_REVOKED);
	}

	/**
	 * A first-visit review of the provider with the household is past its block time and still PENDING
	 * (support.yaml Q7). Decided 2027-01-01 (orchestrator, following the owner's lapse decision): the
	 * overdue block releases the provider's not-yet-begun visits with the household in the category.
	 * As {@link #safeguardingRevoked}: the work with the household for which the provider is no longer
	 * cleared (the block is per category, so other categories' work stays) ends [system,
	 * FIRST_VISIT_REVIEW_OVERDUE]; the visits stay open for staff to staff again, nothing is cancelled,
	 * and recording the review later restores nothing. A review recorded before this runs leaves the
	 * provider cleared, so nothing ends.
	 */
	void firstVisitReviewOverdue(UUID providerId, UUID customerId) {
		endUncleared(providerId, customerId, null, AssignmentEndReason.FIRST_VISIT_REVIEW_OVERDUE);
	}

	/**
	 * Ends the provider's work, with the household when given and on visits starting at or after
	 * {@code from} when given, whose visit still needs the safeguarding clearance and for which the
	 * provider is no longer cleared ({@link SafeguardingGate}), in the CONCURRENCY lock order
	 * ({@link #end}). "Not cleared" includes a Q7 overdue-review block with the household, so a
	 * revocation or a lapse also ends work with a household where a review is overdue: that errs safe,
	 * and the overdue block releases that work itself ({@link #firstVisitReviewOverdue}).
	 */
	private void endUncleared(UUID providerId, @Nullable UUID customerId, @Nullable Instant from,
			AssignmentEndReason reason) {
		inBoundedTransaction(() -> {
			Instant now = this.time.now();
			List<String> held = Stream.of(AssignmentStatus.values())
				.filter(AssignmentStatus::holdsSlot)
				.map(AssignmentStatus::name)
				.toList();
			Map<UUID, OccurrenceView> occurrences = new HashMap<>();
			Map<String, String> currentTiers = this.safeguarding.currentTiers();
			List<Ending> endings = new ArrayList<>();
			for (AssignmentRow row : this.assignments.forProvider(providerId, held)) {
				OccurrenceView occurrence = occurrences.computeIfAbsent(row.occurrenceId(), this.agreements::occurrence);
				if (!occurrence.status().isOpen() || (from != null && occurrence.startsAt().isBefore(from))) {
					continue;
				}
				AgreementView agreement = this.agreements.get(occurrence.agreementId());
				UUID household = agreement.recipientCustomerId();
				if (customerId != null && !customerId.equals(household)) {
					continue;
				}
				Optional<AgreedServiceView> service = this.agreements.agreedService(occurrence.agreementId());
				if (service.isPresent() && (!this.safeguarding.applies(service.get().serviceCode(),
						service.get().riskTierCode(), currentTiers)
						|| this.safeguarding.cleared(service.get().serviceCode(), service.get().riskTierCode(),
								household, agreement.kind() == AgreementKind.PLACEMENT, providerId))) {
					continue;
				}
				AssignmentStatus current = AssignmentStatus.valueOf(row.status());
				if (current.pending()) {
					endings.add(new Ending(row, AssignmentEvent.CANCEL, reason));
				}
				else if (current == AssignmentStatus.ACCEPTED && AssignmentService.withdrawable(occurrence, now)) {
					endings.add(new Ending(row, AssignmentEvent.RELEASE, reason));
				}
			}
			end(endings, now);
		});
	}

	// ---- Occurrence and agreement changes ----

	/**
	 * The occurrence went back from EN_ROUTE to PROVIDER_CONFIRMED (a departure undone, or its lead
	 * replaced en route): it has not begun again, so its ACCEPTED providers are re-checked as
	 * {@link #providerChanged} does for an occurrence that has not begun. An OFFBOARDED one is
	 * RELEASED [system, PROVIDER_OFFBOARDED] before {@code startsAt}, with the lead rows; a SUSPENDED
	 * or ineligible one stays, and its slot shows the cause again, derived when it is read. Pending
	 * work of such a provider was cancelled when their standing changed, whatever the occurrence's
	 * status, so only ACCEPTED work is left to decide.
	 */
	void occurrenceNotBegun(UUID occurrenceId) {
		inBoundedTransaction(() -> {
			// Only occurrences with work of this module are read from scheduling.
			List<AssignmentRow> accepted = this.assignments.forOccurrence(occurrenceId)
				.stream()
				.filter(row -> AssignmentStatus.valueOf(row.status()) == AssignmentStatus.ACCEPTED)
				.toList();
			if (accepted.isEmpty()) {
				return;
			}
			Instant now = this.time.now();
			OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
			if (!AssignmentService.withdrawable(occurrence, now)) {
				return;
			}
			Optional<AgreedServiceView> service = this.agreements.agreedService(occurrence.agreementId());
			List<Ending> endings = new ArrayList<>();
			for (AssignmentRow row : accepted) {
				Standing standing = service.isEmpty() ? Standing.NOT_ELIGIBLE
						: this.standings.of(row.providerId(), service.get().serviceCode());
				if (standing == Standing.OFFBOARDED) {
					endings.add(new Ending(row, AssignmentEvent.RELEASE, AssignmentEndReason.PROVIDER_OFFBOARDED));
				}
			}
			end(endings, now);
		});
	}

	/**
	 * Occurrences were skipped, rescheduled or cancelled ({@code ended}), or a plan change moved
	 * unlocked ones ({@code retimed}), in one transaction and one lock order.
	 * <ul>
	 * <li>An ended occurrence's pending assignments are CANCELLED and its ACCEPTED ones RELEASED, both
	 * with OCCURRENCE_ENDED, their holds released, commitments ended and timers cancelled. No
	 * occurrence row is applied: the occurrence has already moved. One that is open again now (the
	 * event is about an earlier change) is left.</li>
	 * <li>A retimed occurrence's pending assignments whose holds were placed for other times than
	 * the occurrence's now are CANCELLED with OCCURRENCE_RETIMED, their holds released: their holds,
	 * pay and response windows were for the old times. One made for the new times, after the change,
	 * stays. An occurrence with an ACCEPTED assignment is locked, so it is never retimed; one that is
	 * anyway keeps its provider.</li>
	 * </ul>
	 */
	void occurrencesChanged(Collection<UUID> ended, Collection<UUID> retimed) {
		inBoundedTransaction(() -> {
			List<Ending> endings = new ArrayList<>();
			// Only occurrences with work of this module are read from scheduling.
			for (UUID occurrenceId : new TreeSet<>(ended)) {
				List<AssignmentRow> rows = this.assignments.forOccurrence(occurrenceId)
					.stream()
					.filter(row -> AssignmentStatus.valueOf(row.status()).holdsSlot())
					.toList();
				if (rows.isEmpty() || this.agreements.occurrence(occurrenceId).status().isOpen()) {
					continue;
				}
				rows.forEach(row -> endings.add(new Ending(row, AssignmentEvent.OCCURRENCE_CHANGED,
						AssignmentEndReason.OCCURRENCE_ENDED)));
			}
			for (UUID occurrenceId : new TreeSet<>(retimed)) {
				List<AssignmentRow> rows = this.assignments.forOccurrence(occurrenceId)
					.stream()
					.filter(row -> AssignmentStatus.valueOf(row.status()).pending())
					.toList();
				if (rows.isEmpty()) {
					continue;
				}
				// One also reported ended is decided by its status now, as every other: closed, it was
				// ended above; open again, its holds decide.
				OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
				if (!occurrence.status().isOpen()) {
					continue;
				}
				rows.stream()
					.filter(row -> !heldFor(row, occurrence))
					.forEach(row -> endings.add(new Ending(row, AssignmentEvent.OCCURRENCE_CHANGED,
							AssignmentEndReason.OCCURRENCE_RETIMED)));
			}
			end(endings, this.time.now());
		});
	}

	/**
	 * The agreement was cancelled or completed: the pending assignments of its occurrences are
	 * CANCELLED [system] with AGREEMENT_ENDED. ACCEPTED ones of occurrences scheduling kept open stay,
	 * and their slots show AGREEMENT_ENDED, until scheduling ends the occurrence or staff release the
	 * provider: never released silently.
	 */
	void agreementEnded(UUID agreementId) {
		inBoundedTransaction(() -> {
			List<String> pending = Stream.of(AssignmentStatus.values())
				.filter(AssignmentStatus::pending)
				.map(AssignmentStatus::name)
				.toList();
			List<AssignmentRow> rows = this.assignments.forAgreement(agreementId, pending);
			if (rows.isEmpty()) {
				return;
			}
			AgreementStatus agreement = this.agreements.get(agreementId).status();
			if (agreement != AgreementStatus.CANCELLED && agreement != AgreementStatus.COMPLETED) {
				return;
			}
			end(rows.stream()
				.map(row -> new Ending(row, AssignmentEvent.CANCEL, AssignmentEndReason.AGREEMENT_ENDED))
				.toList(), this.time.now());
		});
	}

	// ---- The steps ----

	/** Ends these assignments, in the lock order; one that has moved on under its lock is left. */
	private void end(List<Ending> seen, Instant now) {
		if (seen.isEmpty()) {
			return;
		}
		List<Ending> endings = seen.stream().sorted(Comparator.comparing(ending -> ending.seen().id())).toList();
		// (0) The timers, before any lock of a later step.
		endings.forEach(ending -> cancelTimers(ending.seen().id()));
		// (1) The staffing records.
		new TreeSet<>(endings.stream().map(ending -> ending.seen().occurrenceId()).toList())
			.forEach(occurrenceId -> this.staffing.lock(occurrenceId).orElseThrow());
		// (2) The assignments, each decided again as it is now.
		List<Ending> locked = new ArrayList<>();
		for (Ending ending : endings) {
			AssignmentRow row = this.assignments.lock(ending.seen().id()).orElseThrow();
			if (row.status().equals(ending.seen().status())) {
				locked.add(new Ending(row, ending.event(), ending.reason()));
			}
		}
		if (locked.isEmpty()) {
			return;
		}
		// (3) The providers' work locks.
		this.time.lockAll(locked.stream().map(ending -> ending.seen().providerId()).toList());
		// (4) Their holds and commitments.
		for (Ending ending : locked) {
			AssignmentRow row = ending.seen();
			if (ending.release()) {
				if (row.commitmentId() != null) {
					this.blocks.endCommitment(row.commitmentId(), ending.reason().name(), now);
				}
			}
			else if (row.holdId() != null) {
				Optional<BlockRow> hold = this.blocks.find(row.holdId());
				if (hold.isPresent() && hold.get().active()) {
					this.time.end(hold.get(), HoldEvent.RELEASE, ending.reason().name(), SOURCE);
				}
			}
		}
		// (5) The occurrences whose status decides a release, under their locks.
		Map<UUID, OccurrenceView> decided = new HashMap<>();
		for (UUID occurrenceId : new TreeSet<>(locked.stream()
			.filter(ending -> ending.event() == AssignmentEvent.RELEASE)
			.map(ending -> ending.seen().occurrenceId())
			.toList())) {
			OccurrenceView occurrence = this.agreements.lockForStaffing(occurrenceId);
			if (!AssignmentService.withdrawable(occurrence, now)) {
				// It began after the unlocked read: roll back, and the redelivery leaves it.
				throw new ConcurrencyFailureException("Occurrence " + occurrenceId + " began meanwhile");
			}
			decided.put(occurrenceId, occurrence);
		}
		// (6) The transitions and their history.
		for (Ending ending : locked) {
			AssignmentRow row = ending.seen();
			// The transition table enforces the rule as well (RELEASABLE): a release only of an occurrence
			// that has not begun, as read under its lock in (5).
			AssignmentLifecycle.Context context = (ending.event() == AssignmentEvent.RELEASE)
					? new AssignmentLifecycle.Context(false, true, false, true,
							AssignmentService.withdrawable(Objects.requireNonNull(decided.get(row.occurrenceId())), now))
					: AssignmentLifecycle.Context.NONE;
			this.service.transition(row.withEnd(new End(now, ending.reason().name(), null, null, null)),
					ending.event(), ProviderTime.SYSTEM, context, SOURCE, ending.reason().name());
		}
		for (UUID occurrenceId : new TreeSet<>(decided.keySet())) {
			boolean stillAssigned = this.assignments.forOccurrence(occurrenceId)
				.stream()
				.anyMatch(other -> other.status().equals(AssignmentStatus.ACCEPTED.name()));
			if (!stillAssigned) {
				this.agreements.markAssigned(occurrenceId, false);
			}
			// The lead rows, for a released LEAD (release-lead).
			locked.stream()
				.filter(ending -> ending.event() == AssignmentEvent.RELEASE
						&& ending.seen().occurrenceId().equals(occurrenceId)
						&& ending.seen().role().equals(AssignmentRole.LEAD.name()))
				.findFirst()
				.ifPresent(ending -> this.lead.changed(Objects.requireNonNull(decided.get(occurrenceId)),
						AssignmentRole.LEAD, ProviderTime.SYSTEM, SOURCE, ending.reason().name()));
		}
		UUID marketId = MarketScope.require();
		new TreeSet<>(locked.stream()
			.filter(Ending::release)
			.map(ending -> ending.seen().occurrenceId())
			.toList())
			.forEach(occurrenceId -> this.events
				.publishEvent(new OccurrenceTeamChanged(UuidV7.next(), marketId, occurrenceId, lead(occurrenceId))));
	}

	/**
	 * Runs the work in the caller's transaction (a listener's) or a new one, waiting at most
	 * {@link #LOCK_WAIT} for each lock: a longer wait fails it with a
	 * {@link org.springframework.dao.CannotAcquireLockException}, and the listener is retried.
	 */
	private void inBoundedTransaction(Runnable work) {
		LockWaits.translate("An assignment reaction", () -> this.transaction.execute(status -> {
			this.lockWaits.bound(LOCK_WAIT);
			work.run();
			return Boolean.TRUE;
		}));
	}

	private void cancelTimers(UUID assignmentId) {
		TimerTarget target = TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, assignmentId);
		this.timers.cancel(target, AssignmentService.CANDIDATE_HOLD_ACTION);
		this.timers.cancel(target, AssignmentService.WINDOW_OPEN_ACTION);
		this.timers.cancel(target, AssignmentService.RESPONSE_ACTION);
	}

	/** Whether the pending assignment's hold is for the occurrence's times now. */
	private boolean heldFor(AssignmentRow row, OccurrenceView occurrence) {
		if (row.holdId() == null) {
			return false;
		}
		return this.blocks.find(row.holdId())
			.map(hold -> hold.startsAt().equals(occurrence.startsAt()) && hold.endsAt().equals(occurrence.endsAt()))
			.orElse(false);
	}

	private @Nullable UUID lead(UUID occurrenceId) {
		return this.assignments.forOccurrence(occurrenceId)
			.stream()
			.filter(row -> row.status().equals(AssignmentStatus.ACCEPTED.name())
					&& row.role().equals(AssignmentRole.LEAD.name()))
			.map(AssignmentRow::id)
			.findFirst()
			.orElse(null);
	}

}
