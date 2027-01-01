package com.homeservice.api.assignment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.assignment.AssignmentIdempotency.Replay;
import com.homeservice.api.assignment.AssignmentIdempotency.Run;
import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.assignment.persistence.AssignmentQueries.AssignmentRow;
import com.homeservice.api.assignment.persistence.AssignmentQueries.End;
import com.homeservice.api.assignment.persistence.AssignmentQueries.Offer;
import com.homeservice.api.assignment.persistence.AssignmentQueries.Response;
import com.homeservice.api.assignment.persistence.StaffingQueries;
import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.provider.ProviderAvailabilityService;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.JobCardView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.agreement.ServiceLocationView;
import com.homeservice.api.shared.access.SensitiveDetailsAccess;
import com.homeservice.api.shared.access.SensitiveDetailsAccessLog;

/**
 * The provider app's job offers and jobs (assignment.yaml JOB OFFERS, CUSTOMER DATA IN OFFERS AND
 * JOBS, OFFLINE AND RETRIES; Design §7.2, §7.5): the signed-in provider's offers and their answers,
 * their accepted jobs with the details released for them, and withdrawing from one. Every method
 * takes the signed-in account and works on the provider record linked to it, in the account's
 * market; another provider's assignment, and one never offered to this provider in the app, is
 * answered as not found.
 * <p>
 * An answer carries an Idempotency-Key (scoped to the account and the operation), checked after
 * the assignment is found to be the provider's: a retry gets the first outcome again, rendered
 * from the current state, or its kept refusal. An offer that can no longer be answered is a 409
 * {@code job-offer-unavailable} that never says why.
 */
@Service
public class ProviderJobService {

	static final String ACCEPT_OPERATION = "acceptMyJobOffer";

	static final String DECLINE_OPERATION = "declineMyJobOffer";

	static final String WITHDRAW_OPERATION = "withdrawFromMyJob";

	static final String GET_JOB_OPERATION = "getMyJob";

	static final String LIST_JOBS_OPERATION = "listMyJobs";

	/** The record type of an assignment in the access log (support.yaml AccessedRecordType). */
	static final String ACCESS_RECORD_TYPE = "assignment.assignment";

	/** The section, and the purpose, of a job's details in the access log (support.yaml Q11). */
	static final String JOB_DETAILS_SECTION = "job-details";

	/** The default range of {@link #jobs}: today and the next {@value} days. */
	public static final int DEFAULT_DAYS = 14;

	/** The most days after {@code from} that {@code to} may be (the contract's "at most 31 days"). */
	public static final int MAX_DAYS = 31;

	/** The occurrence statuses whose jobs are no longer listed (the app deletes what it kept). */
	private static final Set<OccurrenceStatus> UNLISTED = EnumSet.of(OccurrenceStatus.SKIPPED,
			OccurrenceStatus.RESCHEDULED, OccurrenceStatus.CANCELLED);

	private static final Logger log = LoggerFactory.getLogger(ProviderJobService.class);

	private final AssignmentService steps;

	private final AssignmentQueries assignments;

	private final StaffingQueries staffing;

	private final AgreementService agreements;

	private final CoverageService coverage;

	private final ProviderSelfService self;

	private final ProviderDirectory providers;

	private final ProviderAvailabilityService calendars;

	private final JobDetailsRelease release;

	private final MarketSettings markets;

	private final AssignmentIdempotency idempotency;

	private final SensitiveDetailsAccessLog accessLog;

	private final Clock clock;

	private final TransactionTemplate reads;

	ProviderJobService(AssignmentService steps, AssignmentQueries assignments, StaffingQueries staffing,
			AgreementService agreements, CoverageService coverage, ProviderSelfService self,
			ProviderDirectory providers, ProviderAvailabilityService calendars, JobDetailsRelease release,
			MarketSettings markets, AssignmentIdempotency idempotency, SensitiveDetailsAccessLog accessLog, Clock clock,
			PlatformTransactionManager transactionManager) {
		this.steps = steps;
		this.assignments = assignments;
		this.staffing = staffing;
		this.agreements = agreements;
		this.coverage = coverage;
		this.self = self;
		this.providers = providers;
		this.calendars = calendars;
		this.release = release;
		this.markets = markets;
		this.idempotency = idempotency;
		this.accessLog = accessLog;
		this.clock = clock;
		this.reads = new TransactionTemplate(transactionManager);
		this.reads.setReadOnly(true);
	}

	// ---- Offers ----

	/** The provider's open offers (OFFERED and AWAITING_RESPONSE), the one whose {@code respondBy} comes first first. */
	public List<MyJobOfferView> offers(UUID accountId) {
		return read(() -> {
			UUID providerId = this.self.recordOf(accountId);
			Instant now = this.clock.instant();
			return this.assignments
				.forProvider(providerId,
						List.of(AssignmentStatus.OFFERED.name(), AssignmentStatus.AWAITING_RESPONSE.name()))
				.stream()
				.filter(row -> row.offer() != null)
				.map(row -> offerView(row, now))
				.flatMap(Optional::stream)
				.sorted(Comparator.comparing(MyJobOfferView::respondBy).thenComparing(MyJobOfferView::assignmentId))
				.toList();
		});
	}

	/**
	 * One offer made to the provider in the app, in any state since.
	 * @throws AssignmentNotFoundException if it is not an offer made to this provider
	 */
	public MyJobOfferView offer(UUID accountId, UUID assignmentId) {
		return read(() -> {
			AssignmentRow row = ownOffer(assignmentId, this.self.recordOf(accountId));
			return offerView(row, this.clock.instant()).orElseThrow(() -> new AssignmentNotFoundException(assignmentId));
		});
	}

	/**
	 * Accepts an open offer ({@code acceptMyJobOffer}) and answers with the job.
	 * @param recordedAt the device's time of the tap, kept as a claim
	 * @throws AssignmentNotFoundException if it is not an offer made to this provider, or (on a replay)
	 * the provider no longer has the job
	 * @throws InvalidAssignmentInputException if {@code recordedAt} is in the future
	 * @throws JobOfferUnavailableException if the offer can no longer be accepted, for any reason
	 * @throws CandidateSearchBusyException when the provider's re-check gets no turn (503)
	 */
	public MyJobView accept(UUID accountId, UUID assignmentId, @Nullable Instant recordedAt, String idempotencyKey,
			String path) {
		UUID providerId = read(() -> {
			UUID id = this.self.recordOf(accountId);
			ownOffer(assignmentId, id);
			return id;
		});
		requireNotInFuture(recordedAt);
		AssignmentIdempotency.Start start = this.idempotency.start(new AssignmentIdempotency.Request(accountId,
				ACCEPT_OPERATION, idempotencyKey, "POST", path, fields(recordedAt, null)));
		if (start instanceof Replay replay) {
			throwRefusal(replay);
			return job(accountId, assignmentId, ACCEPT_OPERATION);
		}
		Run run = (Run) start;
		try {
			this.steps.acceptByProvider(assignmentId, providerId, accountId, recordedAt, run);
		}
		catch (RuntimeException ex) {
			RuntimeException answered = unavailable(ex);
			this.idempotency.settle(run, answered);
			throw answered;
		}
		return job(accountId, assignmentId, ACCEPT_OPERATION);
	}

	/**
	 * Declines an open offer ({@code declineMyJobOffer}) and answers with the offer.
	 * @throws AssignmentNotFoundException if it is not an offer made to this provider
	 * @throws InvalidAssignmentInputException if {@code recordedAt} is in the future
	 * @throws JobOfferUnavailableException if the offer is no longer open, or {@code respondBy} passed
	 */
	public MyJobOfferView decline(UUID accountId, UUID assignmentId, @Nullable JobDeclineReasonCode reasonCode,
			@Nullable Instant recordedAt, String idempotencyKey, String path) {
		UUID providerId = read(() -> {
			UUID id = this.self.recordOf(accountId);
			ownOffer(assignmentId, id);
			return id;
		});
		requireNotInFuture(recordedAt);
		AssignmentIdempotency.Start start = this.idempotency.start(new AssignmentIdempotency.Request(accountId,
				DECLINE_OPERATION, idempotencyKey, "POST", path,
				fields(recordedAt, (reasonCode != null) ? reasonCode.name() : null)));
		if (start instanceof Replay replay) {
			throwRefusal(replay);
			return offer(accountId, assignmentId);
		}
		Run run = (Run) start;
		try {
			this.steps.declineByProvider(assignmentId, providerId, accountId, reasonCode, recordedAt, run);
		}
		catch (RuntimeException ex) {
			RuntimeException answered = unavailable(ex);
			this.idempotency.settle(run, answered);
			throw answered;
		}
		return offer(accountId, assignmentId);
	}

	// ---- Jobs ----

	/**
	 * The provider's ACCEPTED jobs whose occurrence starts between two local dates (in each
	 * occurrence's time zone), earliest first; by default today in the provider's time zone to today
	 * plus {@value #DEFAULT_DAYS} days. Jobs of skipped, rescheduled or cancelled occurrences are left out.
	 * @throws InvalidDateRangeException when {@code to} is before {@code from} or more than
	 * {@value #MAX_DAYS} days after it
	 */
	public List<MyJobView> jobs(UUID accountId, @Nullable LocalDate from, @Nullable LocalDate to) {
		List<SensitiveDetailsAccess> accesses = new ArrayList<>();
		List<MyJobView> listed = read(() -> {
			UUID providerId = this.self.recordOf(accountId);
			Instant now = this.clock.instant();
			ZoneId zone = this.calendars.get(providerId).timeZone();
			LocalDate first = (from != null) ? from : now.atZone(zone).toLocalDate();
			LocalDate last = (to != null) ? to : first.plusDays(DEFAULT_DAYS);
			if (last.isBefore(first)) {
				throw new InvalidDateRangeException("to is before from");
			}
			if (ChronoUnit.DAYS.between(first, last) > MAX_DAYS) {
				throw new InvalidDateRangeException("to is more than " + MAX_DAYS + " days after from");
			}
			ProviderCandidateView provider = this.providers.find(providerId).orElseThrow();
			Map<String, JobDetailsRelease.Release> receives = new HashMap<>();
			List<MyJobView> jobs = new ArrayList<>();
			for (AssignmentRow row : this.assignments.forProvider(providerId,
					List.of(AssignmentStatus.ACCEPTED.name()))) {
				OccurrenceView occurrence = this.agreements.occurrence(row.occurrenceId());
				LocalDate day = occurrence.startsAt().atZone(occurrence.timeZone()).toLocalDate();
				if (UNLISTED.contains(occurrence.status()) || day.isBefore(first) || day.isAfter(last)) {
					continue;
				}
				jobView(row, occurrence, provider, now, receives, accesses, LIST_JOBS_OPERATION).ifPresent(jobs::add);
			}
			jobs.sort(Comparator.comparing(MyJobView::startsAt).thenComparing(MyJobView::assignmentId));
			return jobs;
		});
		// Before the details leave the server, after the read-only transaction (support.yaml ACCESS LOG).
		this.accessLog.record(accesses);
		return listed;
	}

	/**
	 * One of the provider's ACCEPTED jobs, with its details while they are released.
	 * @throws AssignmentNotFoundException for any other assignment, including one the provider was
	 * released from
	 */
	public MyJobView job(UUID accountId, UUID assignmentId) {
		return job(accountId, assignmentId, GET_JOB_OPERATION);
	}

	private MyJobView job(UUID accountId, UUID assignmentId, String operationId) {
		List<SensitiveDetailsAccess> accesses = new ArrayList<>();
		MyJobView job = read(() -> {
			UUID providerId = this.self.recordOf(accountId);
			AssignmentRow row = ownJob(assignmentId, providerId);
			OccurrenceView occurrence = this.agreements.occurrence(row.occurrenceId());
			ProviderCandidateView provider = this.providers.find(providerId).orElseThrow();
			return jobView(row, occurrence, provider, this.clock.instant(), new HashMap<>(), accesses, operationId)
				.orElseThrow(() -> new AssignmentNotFoundException(assignmentId));
		});
		// Before the details leave the server, after the read-only transaction (support.yaml ACCESS LOG).
		this.accessLog.record(accesses);
		return job;
	}

	/**
	 * Withdraws from an accepted job ({@code withdrawFromMyJob}): only while the occurrence is
	 * SCHEDULED or PROVIDER_CONFIRMED and before its start. A retry with the key of a withdrawal that
	 * succeeded answers as the first did, although the assignment is no longer ACCEPTED.
	 * @throws AssignmentNotFoundException if it is not the provider's assignment, or, for a new key,
	 * not their ACCEPTED one
	 * @throws InvalidAssignmentInputException if {@code recordedAt} is in the future
	 * @throws AssignmentStateConflictException when it is too late to withdraw in the app
	 */
	public void withdraw(UUID accountId, UUID assignmentId, JobWithdrawalReasonCode reasonCode,
			@Nullable Instant recordedAt, String idempotencyKey, String path) {
		UUID providerId = read(() -> {
			UUID id = this.self.recordOf(accountId);
			AssignmentRow row = this.assignments.find(assignmentId)
				.orElseThrow(() -> new AssignmentNotFoundException(assignmentId));
			if (!row.providerId().equals(id)) {
				throw new AssignmentNotFoundException(assignmentId);
			}
			return id;
		});
		requireNotInFuture(recordedAt);
		AssignmentIdempotency.Start start = this.idempotency.start(new AssignmentIdempotency.Request(accountId,
				WITHDRAW_OPERATION, idempotencyKey, "POST", path, fields(recordedAt, reasonCode.name())));
		if (start instanceof Replay replay) {
			throwRefusal(replay);
			return;
		}
		Run run = (Run) start;
		try {
			this.steps.withdrawByProvider(assignmentId, providerId, accountId, reasonCode, run);
		}
		catch (RuntimeException ex) {
			this.idempotency.settle(run, ex);
			throw ex;
		}
	}

	// ---- Views ----

	private Optional<MyJobOfferView> offerView(AssignmentRow row, Instant now) {
		Offer offer = Objects.requireNonNull(row.offer());
		OccurrenceView occurrence = this.agreements.occurrence(row.occurrenceId());
		Optional<AgreedServiceView> service = this.agreements.agreedService(occurrence.agreementId());
		Optional<CoverageZoneView> area = this.agreements.serviceLocation(occurrence.agreementId()).flatMap(this::area);
		if (service.isEmpty() || area.isEmpty()) {
			log.warn("Leaving out offer {}: its agreement has no service or area to show", row.id());
			return Optional.empty();
		}
		AssignmentStatus status = AssignmentStatus.valueOf(row.status());
		MyJobOfferStatus shown = offerStatus(status);
		Set<MyJobAction> actions = (shown == MyJobOfferStatus.OPEN && now.isBefore(offer.respondBy()))
				? EnumSet.of(MyJobAction.ACCEPT, MyJobAction.DECLINE) : EnumSet.noneOf(MyJobAction.class);
		return Optional.of(new MyJobOfferView(row.id(), shown, AssignmentRole.valueOf(row.role()),
				Math.max(1, this.staffing.slots(row.occurrenceId()).size()), service.get().serviceCode(),
				service.get().variantCode(), occurrence.startsAt(), occurrence.endsAt(), occurrence.timeZone(),
				area.get(), row.approximateDistanceKm(), pay(row), offer.offeredAt(), offer.windowOpensAt(),
				offer.respondBy(), (shown == MyJobOfferStatus.OPEN) ? null : decidedAt(row), actions));
	}

	/** The offer's status as the provider sees it; never why it is no longer available. */
	static MyJobOfferStatus offerStatus(AssignmentStatus status) {
		return switch (status) {
			case OFFERED, AWAITING_RESPONSE -> MyJobOfferStatus.OPEN;
			case ACCEPTED -> MyJobOfferStatus.ACCEPTED;
			case DECLINED -> MyJobOfferStatus.DECLINED;
			case EXPIRED -> MyJobOfferStatus.EXPIRED;
			case CANCELLED, RELEASED -> MyJobOfferStatus.NO_LONGER_AVAILABLE;
			case CANDIDATE_IDENTIFIED -> throw new IllegalStateException("A candidate has no offer");
		};
	}

	private static @Nullable Instant decidedAt(AssignmentRow row) {
		Response response = row.response();
		End end = row.end();
		if (response != null) {
			return response.recordedAt();
		}
		return (end != null) ? end.at() : null;
	}

	/**
	 * The job as the provider sees it. Released details of an enhanced-tier job are the child's or
	 * elderly person's details (support.yaml Q11): each is added to {@code accesses}, which the caller
	 * records before it returns the view.
	 */
	private Optional<MyJobView> jobView(AssignmentRow row, OccurrenceView occurrence, ProviderCandidateView provider,
			Instant now, Map<String, JobDetailsRelease.Release> receives, List<SensitiveDetailsAccess> accesses,
			String operationId) {
		Optional<AgreedServiceView> agreed = this.agreements.agreedService(occurrence.agreementId());
		Optional<ServiceLocationView> location = this.agreements.serviceLocation(occurrence.agreementId());
		Optional<CoverageZoneView> area = location.flatMap(this::area);
		if (agreed.isEmpty() || area.isEmpty()) {
			log.warn("Leaving out job {}: its agreement has no service or area to show", row.id());
			return Optional.empty();
		}
		AgreedServiceView service = agreed.get();
		AssignmentProperties.Jobs settings = this.markets.current().settings().jobs();
		JobDetailsRelease.Window window = JobDetailsRelease.Window.of(occurrence, settings);
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		UUID household = agreement.recipientCustomerId();
		boolean forPlacement = agreement.kind() == AgreementKind.PLACEMENT;
		JobDetailsRelease.Release release = receives.computeIfAbsent(
				service.serviceCode() + "|" + service.riskTierCode() + "|" + household + "|" + forPlacement,
				ignored -> this.release.decide(provider, service, household, forPlacement));
		boolean mayReceive = release.released();
		// The contract's MyJobDetails requires the first name of the person at home: a job card without
		// one has no details to show (WITHHELD; the provider calls operations).
		JobCardView card = this.agreements.jobCard(occurrence.agreementId()).orElse(null);
		String firstName = (card != null) ? card.recipientFirstName() : null;
		MyJobDetailsStatus detailsStatus = JobDetailsRelease.status(occurrence, window, mayReceive, firstName != null,
				now);
		MyJobView.Details details = null;
		if (detailsStatus == MyJobDetailsStatus.RELEASED) {
			// The one place a job's household details are built for a provider.
			if (release == JobDetailsRelease.Release.RELEASED_LOGGED) {
				accesses.add(SensitiveDetailsAccess.byAssignedProvider(provider.id(), row.id(), household,
						ACCESS_RECORD_TYPE, row.id(), List.of(JOB_DETAILS_SECTION), JOB_DETAILS_SECTION, operationId));
			}
			ServiceLocationView at = location.get();
			details = new MyJobView.Details(at.address(), at.coverageZoneId(), at.pin(), Objects.requireNonNull(firstName),
					JobDetailsRelease.maskPhoneNumbers(Objects.requireNonNull(card).customerNotes(),
							settings.notesPhoneMinDigits()),
					team(row));
		}
		Set<MyJobAction> actions = AssignmentService.withdrawable(occurrence, now) ? EnumSet.of(MyJobAction.WITHDRAW)
				: EnumSet.noneOf(MyJobAction.class);
		return Optional.of(new MyJobView(row.id(), row.occurrenceId(), AssignmentRole.valueOf(row.role()),
				occurrence.status(), service.serviceCode(), service.variantCode(), occurrence.startsAt(),
				occurrence.endsAt(), occurrence.timeZone(), area.get(), pay(row), detailsStatus, window.availableFrom(),
				window.retainUntil(), details, actions));
	}

	/** The other providers ACCEPTED on the occurrence: LEAD first, then by assignment. */
	private List<MyJobView.TeamMember> team(AssignmentRow row) {
		List<AssignmentRow> others = this.assignments.forOccurrence(row.occurrenceId())
			.stream()
			.filter(other -> !other.id().equals(row.id()) && other.status().equals(AssignmentStatus.ACCEPTED.name()))
			.sorted(Comparator.comparing((AssignmentRow other) -> AssignmentRole.valueOf(other.role()))
				.thenComparing(AssignmentRow::id))
			.toList();
		if (others.isEmpty()) {
			return List.of();
		}
		Map<UUID, ProviderCandidateView> byId = new HashMap<>();
		this.providers.findByIds(others.stream().map(AssignmentRow::providerId).distinct().toList())
			.forEach(found -> byId.put(found.id(), found));
		List<MyJobView.TeamMember> team = new ArrayList<>();
		for (AssignmentRow other : others) {
			ProviderCandidateView member = byId.get(other.providerId());
			if (member != null) {
				team.add(new MyJobView.TeamMember(other.id(), AssignmentRole.valueOf(other.role()), member.firstName()));
			}
		}
		return team;
	}

	/** The zone recorded with the agreement's location, or the active zone covering its pin now. */
	private Optional<CoverageZoneView> area(ServiceLocationView location) {
		return this.coverage.findActiveZones()
			.stream()
			.filter(zone -> zone.id().equals(location.coverageZoneId()))
			.findFirst()
			.or(() -> this.coverage.findCoveringZone(location.pin()));
	}

	private AssignmentView.Pay pay(AssignmentRow row) {
		AssignmentQueries.Pay stored = row.pay();
		return new AssignmentView.Pay(stored.total(),
				this.assignments.payLines(row.id())
					.stream()
					.map(line -> new AssignmentView.PayLine(line.type(), line.amount(), line.paidMinutes()))
					.toList(),
				stored.publicHoliday(), stored.payBookRef(), stored.payBookHash(), stored.evaluatedAt());
	}

	// ---- Checks ----

	/** An offer the app showed this provider; anything else is answered as not found. */
	private AssignmentRow ownOffer(UUID assignmentId, UUID providerId) {
		AssignmentRow row = this.assignments.find(assignmentId)
			.orElseThrow(() -> new AssignmentNotFoundException(assignmentId));
		if (!row.providerId().equals(providerId) || row.offer() == null) {
			throw new AssignmentNotFoundException(assignmentId);
		}
		return row;
	}

	private AssignmentRow ownJob(UUID assignmentId, UUID providerId) {
		AssignmentRow row = this.assignments.find(assignmentId)
			.orElseThrow(() -> new AssignmentNotFoundException(assignmentId));
		if (!row.providerId().equals(providerId)
				|| AssignmentStatus.valueOf(row.status()) != AssignmentStatus.ACCEPTED) {
			throw new AssignmentNotFoundException(assignmentId);
		}
		return row;
	}

	/**
	 * A device time later than the server's, beyond the market's {@code recordedAtMaxClockSkew}
	 * (ILLUSTRATIVE), is refused; a phone whose clock is a little fast is not.
	 */
	private void requireNotInFuture(@Nullable Instant recordedAt) {
		Duration skew = this.markets.current().settings().jobs().recordedAtMaxClockSkew();
		if (recordedAt != null && recordedAt.isAfter(this.clock.instant().plus(skew))) {
			throw new InvalidAssignmentInputException("The time is in the future.", "/recordedAt", "in_future");
		}
	}

	private static List<@Nullable String> fields(@Nullable Instant recordedAt, @Nullable String reasonCode) {
		List<@Nullable String> fields = new ArrayList<>();
		fields.add((recordedAt != null) ? recordedAt.toString() : null);
		fields.add(reasonCode);
		return fields;
	}

	private static void throwRefusal(Replay replay) {
		IdempotentRefusalReplayException refusal = replay.refusal();
		if (refusal != null) {
			throw refusal;
		}
	}

	/**
	 * A refused answer to an offer as the provider is told it: {@code job-offer-unavailable}, never
	 * why. Kept for the key's retries when it is final (the offer's state, a blocker, the agreement);
	 * not kept when it came from a concurrent change, which a retry may resolve.
	 */
	static RuntimeException unavailable(RuntimeException failure) {
		if (failure instanceof AssignmentStateConflictException || failure instanceof InvalidAssignmentInputException
				|| failure instanceof OverrideApprovalPendingException
				|| failure instanceof OverrideApprovalRejectedException
				|| failure instanceof AutomaticRunActiveException) {
			return new JobOfferUnavailableException(true, failure);
		}
		if (failure instanceof OptimisticLockingFailureException || failure instanceof PessimisticLockingFailureException
				|| failure instanceof ProviderHoldConflictException) {
			return new JobOfferUnavailableException(false, failure);
		}
		return failure;
	}

	private <T> T read(Supplier<T> work) {
		return Objects.requireNonNull(this.reads.execute(status -> work.get()));
	}

}
