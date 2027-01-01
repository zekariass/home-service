package com.homeservice.api.assignment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.assignment.CandidateQuery.OccurrenceTarget;
import com.homeservice.api.assignment.CandidateQuery.RequestTarget;
import com.homeservice.api.assignment.CandidateSearchView.Availability;
import com.homeservice.api.assignment.CandidateSearchView.Blocker;
import com.homeservice.api.assignment.CandidateSearchView.Candidate;
import com.homeservice.api.assignment.CandidateSearchView.Continuity;
import com.homeservice.api.assignment.CandidateSearchView.NotAssignable;
import com.homeservice.api.assignment.CandidateSearchView.Rating;
import com.homeservice.api.assignment.CandidateSearchView.ScoreComponent;
import com.homeservice.api.assignment.CandidateSearchView.TargetSummary;
import com.homeservice.api.assignment.CandidateSearchView.TargetType;
import com.homeservice.api.assignment.CandidateSearchView.TimeBlockSpan;
import com.homeservice.api.assignment.CandidateSearchView.Workload;
import com.homeservice.api.assignment.ProviderRatingSource.RatingSummary;
import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.assignment.persistence.AssignmentQueries.AssignmentRow;
import com.homeservice.api.assignment.persistence.CandidateSearchLog;
import com.homeservice.api.assignment.persistence.CandidateTargetQueries;
import com.homeservice.api.assignment.persistence.CandidateTargetQueries.TargetRow;
import com.homeservice.api.assignment.persistence.SearchPointQueries;
import com.homeservice.api.assignment.persistence.SearchPointQueries.RoundedDistance;
import com.homeservice.api.assignment.persistence.StaffingQueries;
import com.homeservice.api.assignment.persistence.StaffingQueries.SlotRow;
import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.BlockRow;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.provider.EligibilityReason;
import com.homeservice.api.provider.ProviderAccess;
import com.homeservice.api.provider.ProviderAvailabilityMatch;
import com.homeservice.api.provider.ProviderAvailabilityQuery;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderEligibilityView;
import com.homeservice.api.provider.ProviderInvalidInputException;
import com.homeservice.api.provider.ProviderRequirementsView.CertificationLevel;
import com.homeservice.api.provider.ProviderRequirementsView.SkillDefinition;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.scheduling.agreement.ServiceLocationView;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The staff candidate search (Design §8.1, §8.2; assignment.yaml CANDIDATE SEARCH, BLOCKERS, FLAGS,
 * RANKING): for a slot of an occurrence or a booking request's time, the assignable providers,
 * ranked, with their flags, and the providers who fail a mandatory requirement, with their
 * blockers. It holds no time and changes no assignment; assigning re-checks everything (P1.C1b).
 * <p>
 * How it answers within its time budget on a launch-city dataset: everything that can be read for
 * all providers at once is read in bulk first (the providers of the service's category, one PostGIS
 * query for the rounded distances from the search points, availability, holds and commitments, and
 * the SPIs), and the blockers that come from those, the flags and the score are computed in memory.
 * The provider module's eligibility check and the search-point reconciliation against the current
 * home location are per provider, so they run only for the providers the search is about to list,
 * walking them in list order until the lists are full, a few at a time in parallel
 * ({@link ProviderChecks}). So:
 * <ul>
 * <li>a provider whose search point is redrawn by that reconciliation (the home left the annulus)
 * or is awaiting review is left out of this search: the next one places them by their new point;
 * <li>{@code notAssignable} holds the providers with a bulk blocker (time, leave, work limit,
 * household, meet-and-greet), each with their eligibility reasons too, and the ineligible
 * providers the walk met while filling the candidates; a provider whose only blocker is
 * eligibility and who is farther than the walk reached is not listed (a bulk eligibility read in
 * the provider module is a follow-up);
 * <li>only ACTIVE providers with the service's category activated are read
 * ({@link ProviderDirectory#findActiveInCategory}), so a SUSPENDED provider is in neither list.
 * </ul>
 * For an occurrence, a provider with a pending or ACCEPTED assignment on it has the
 * ALREADY_ON_OCCURRENCE blocker, and one who declined, let an offer expire or was released from it
 * has the RESPONDED_BEFORE flag. Continuity's previous visits need the occurrences' outcomes from
 * scheduling, a P1.C1b-2 follow-up; until then they are zero.
 */
@Service
public class CandidateSearch {

	/** The AuditLog action of a search. */
	public static final String SEARCH_ACTION = "assignment.candidate-search";

	static final String OCCURRENCE_TARGET_TYPE = "scheduling.occurrence";

	static final String REQUEST_TARGET_TYPE = "booking.request";

	private static final Duration RATE_PERIOD = Duration.ofHours(1);

	private static final Set<OccurrenceStatus> OPEN_STATUSES = Set.of(OccurrenceStatus.SCHEDULED,
			OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.EN_ROUTE);

	private static final BigDecimal FOUR = BigDecimal.valueOf(4);

	private final MarketSettings markets;

	private final ConfigVersions versions;

	private final AgreementService agreements;

	private final CatalogueService catalogue;

	private final ProviderDirectory directory;

	private final ProviderEligibilityService eligibility;

	private final ProviderAvailabilityQuery availability;

	private final TimeBlockQueries blocks;

	private final SearchPoints points;

	private final SearchPointQueries pointQueries;

	private final CandidateTargetQueries targets;

	private final CandidateSearchLog log;

	private final StaffingQueries staffing;

	private final AssignmentQueries assignments;

	private final AuditLog audit;

	private final ObjectProvider<ProviderRatingSource> ratings;

	private final ObjectProvider<HouseholdBlockSource> householdBlocks;

	private final ObjectProvider<PreferredProviderSource> preferences;

	private final ProviderChecks checks;

	private final SafeguardingGate safeguarding;

	private final SearchAdmission admission;

	private final TransactionTemplate transaction;

	private final TransactionTemplate ownTransaction;

	private final TransactionTemplate ownReadOnlyTransaction;

	private final Clock clock;

	CandidateSearch(MarketSettings markets, ConfigVersions versions, AgreementService agreements,
			CatalogueService catalogue, ProviderDirectory directory, ProviderEligibilityService eligibility,
			ProviderAvailabilityQuery availability, TimeBlockQueries blocks, SearchPoints points,
			SearchPointQueries pointQueries, CandidateTargetQueries targets, CandidateSearchLog log,
			StaffingQueries staffing, AssignmentQueries assignments, AuditLog audit,
			ObjectProvider<ProviderRatingSource> ratings, ObjectProvider<HouseholdBlockSource> householdBlocks,
			ObjectProvider<PreferredProviderSource> preferences, ProviderChecks checks, SearchAdmission admission,
			SafeguardingGate safeguarding, PlatformTransactionManager transactionManager, Clock clock) {
		this.markets = markets;
		this.versions = versions;
		this.agreements = agreements;
		this.catalogue = catalogue;
		this.directory = directory;
		this.eligibility = eligibility;
		this.availability = availability;
		this.blocks = blocks;
		this.points = points;
		this.pointQueries = pointQueries;
		this.targets = targets;
		this.log = log;
		this.staffing = staffing;
		this.assignments = assignments;
		this.audit = audit;
		this.ratings = ratings;
		this.householdBlocks = householdBlocks;
		this.preferences = preferences;
		this.checks = checks;
		this.admission = admission;
		this.safeguarding = safeguarding;
		this.transaction = new TransactionTemplate(transactionManager);
		this.ownTransaction = new TransactionTemplate(transactionManager);
		this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.ownReadOnlyTransaction = new TransactionTemplate(transactionManager);
		this.ownReadOnlyTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.ownReadOnlyTransaction.setReadOnly(true);
		this.clock = clock;
	}

	/**
	 * Who searches: a staff user, and whether they may see vetting details (provider Q25).
	 * @param staffUserId the staff user's identity ID, for the rate limit and the AuditLog
	 */
	public record Caller(UUID staffUserId, boolean viewVettingDetails) {

		public Caller {
			Objects.requireNonNull(staffUserId, "staffUserId");
		}

	}

	/**
	 * Runs a search in the current market: rate-limited per staff user, and recorded in the
	 * AuditLog with the target, the radius and the provider IDs of both lists. For a REQUEST
	 * target, it also counts the search on booking's recorded target (so a later pin move is
	 * audited, {@link CandidateTargets#record}).
	 * <p>
	 * Transactions: the rate limit's count and record commit first, on their own, under the staff
	 * user's lock; the provider module's bulk reads run in their own read-only transaction, so their
	 * entities never enter the caller's persistence context; search-point draws and redraws commit on
	 * their own ({@link SearchPoints}); the per-provider checks run on other connections
	 * ({@link ProviderChecks}). The rest, with the AuditLog entry, runs in the caller's transaction,
	 * or a new one. A caller in a transaction must not have appended to this market's AuditLog in it
	 * yet: the checks of a caller with {@code provider.view-vetting-details}, and the cap of a search
	 * point's redraws, append to that chain on other connections and would wait for the caller's
	 * commit. Their lock waits are bounded, so such a search fails after
	 * {@link SearchPoints#OWN_TRANSACTION_LOCK_WAIT} instead of waiting forever.
	 * @throws CandidateSearchBusyException when {@code max-concurrent-searches} are running and none
	 * ends within {@code search-admission-wait}
	 * @throws CandidateSearchRateLimitedException above {@code candidateSearchesPerStaffPerHour}
	 * @throws com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException for an
	 * occurrence not in the market
	 * @throws SlotNotFoundException for a slot that is not the occurrence's
	 * @throws InvalidAssignmentInputException for a target or filter the records cannot answer
	 * @throws org.springframework.dao.CannotAcquireLockException when a transaction the search starts
	 * on another connection waits longer than {@link SearchPoints#OWN_TRANSACTION_LOCK_WAIT} for a lock
	 */
	public CandidateSearchView search(CandidateQuery query, Caller caller) {
		MarketScope.require();
		try (SearchAdmission.Turn turn = this.admission.enter()) {
			Instant now = this.clock.instant();
			MarketSettings.Current market = this.markets.current();
			this.ownTransaction.executeWithoutResult(status -> limitRate(caller.staffUserId(), now, market.settings()));
			return Objects.requireNonNull(this.transaction.execute(status -> run(query, caller, now, market)));
		}
	}

	/**
	 * One provider as a slot's search would show them now, at the market's maximum radius: their
	 * blockers, flags, whether they are RECOMMENDED and their rank, recomputed on the server whatever a
	 * UI showed (OVERRIDES AND MAKER-CHECKER). Not a search: no rate limit and no AuditLog entry, but
	 * it takes a turn of {@link SearchAdmission} as a search does, because it uses the same
	 * connections (its own transaction, the search-point draws and the {@link ProviderChecks}
	 * threads), so the connection pool's budget covers it ({@link AssignmentConfiguration}).
	 * <p>
	 * Runs before the assignment step's transaction, never inside one (that would hold a third
	 * connection, and the step's locks, for the whole assessment). What can change before the step
	 * commits, the provider's time, the step checks again under the provider's work lock
	 * ({@link #timeBlockers}).
	 * @param ignoredAssignment an assignment whose own hold and presence on the occurrence are not
	 * counted against it (a later step of that assignment), or null
	 * @return the assessment, {@link SlotAssessment#found()} false when the provider is in neither
	 * list (not ACTIVE in the category, no home location, beyond the maximum radius, or a search point
	 * awaiting review)
	 * @throws CandidateSearchBusyException when {@code max-concurrent-searches} searches and
	 * assessments are running and none ends within {@code search-admission-wait}
	 * @throws IllegalStateException inside a transaction
	 */
	SlotAssessment assessForSlot(OccurrenceTarget target, UUID providerId, UUID staffUserId,
			@Nullable UUID ignoredAssignment) {
		MarketScope.require();
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("A slot assessment runs before the assignment step's transaction");
		}
		try (SearchAdmission.Turn turn = this.admission.enter()) {
			return Objects.requireNonNull(this.transaction
				.execute(status -> assess(target, providerId, staffUserId, ignoredAssignment)));
		}
	}

	private SlotAssessment assess(OccurrenceTarget target, UUID providerId, UUID staffUserId,
			@Nullable UUID ignoredAssignment) {
		MarketSettings.Current market = this.markets.current();
		AssignmentProperties.Market settings = market.settings();
		Instant now = this.clock.instant();
		Resolved resolved = resolveOccurrence(target, true);
		int radius = settings.roundUp(settings.candidateSearchMaxRadiusMeters());
		int defaultRadius = settings.roundUp(settings.candidateSearchDefaultRadiusMeters());
		RankingConfig.Active ranking = RankingConfig.activeAt(this.versions, now);
		List<SkillDefinition> skills = relevantSkills(resolved);
		List<ProviderCandidateView> active = Objects.requireNonNull(this.ownReadOnlyTransaction
			.execute(status -> this.directory.findActiveInCategory(resolved.service().categoryCode())));
		Map<UUID, ProviderCandidateView> providers = new HashMap<>();
		active.forEach(provider -> providers.put(provider.id(), provider));
		this.points.ensure(providers.keySet(), settings);
		Map<UUID, Integer> distances = new LinkedHashMap<>();
		for (RoundedDistance found : this.pointQueries.within(resolved.pin().latitude(), resolved.pin().longitude(),
				radius, settings.candidateDistanceRoundingMeters())) {
			if (providers.containsKey(found.providerId())) {
				distances.put(found.providerId(), found.roundedMeters());
			}
		}
		CandidateQuery query = new CandidateQuery(target, radius, List.of(), null, false, false, CandidateSort.SCORE,
				CandidateQuery.MAX_LIMIT);
		List<Assessed> assessed = assess(query, resolved, settings, ranking.content(), skills, providers, distances,
				radius, defaultRadius, now, ignoredAssignment);
		Optional<Assessed> mine = assessed.stream().filter(provider -> provider.id().equals(providerId)).findFirst();
		if (mine.isEmpty()) {
			return SlotAssessment.notFound(providerId, resolved.summary());
		}
		Walk walk = new Walk(resolved, settings, new Caller(staffUserId, false));
		if (!walk.usable(providerId)) {
			return SlotAssessment.notFound(providerId, resolved.summary());
		}
		List<CandidateBlockerCode> blockers = new ArrayList<>();
		if (!walk.eligible(providerId)) {
			blockers.add(CandidateBlockerCode.PROVIDER_NOT_ELIGIBLE);
		}
		mine.get().blockers().forEach(blocker -> blockers.add(blocker.code()));
		Set<UUID> recommended = recommend(assessed, ranking.content().recommendedCandidateCount(), walk);
		Integer rank = null;
		if (blockers.isEmpty()) {
			List<Assessed> listed = walkCandidates(assessed, query, walk);
			for (int index = 0; index < listed.size(); index++) {
				if (listed.get(index).id().equals(providerId)) {
					rank = index + 1;
				}
			}
		}
		boolean enhanced = this.markets.needsMeetAndGreet(resolved.summary().riskTierCode(),
				resolved.service().riskTier().code());
		return new SlotAssessment(providerId, true, mine.get().provider().reference(),
				mine.get().provider().firstName(), List.copyOf(blockers), List.copyOf(mine.get().flags()),
				recommended.contains(providerId), rank, mine.get().distance(), mine.get().skills(), resolved.summary(),
				enhanced ? new SlotAssessment.Safeguarding(resolved.service().code(), resolved.summary().riskTierCode(),
						resolved.customerId(), resolved.forPlacement()) : null);
	}

	/**
	 * The provider's safeguarding blocker for the slot now, or null when cleared or not needed: what
	 * an assignment step checks again inside its transaction, after its locks, so a revocation
	 * committed after the assessment still refuses the step (support.yaml Q9). Fail-closed. The
	 * meet-and-greet is read without a lock: a revocation committing in the same milliseconds can be
	 * missed, and then the revocation's reaction ({@link AssignmentReactions#safeguardingRevoked})
	 * may read the assignments before this step commits; such work stays flagged PROVIDER_NOT_ELIGIBLE
	 * with its details withheld until staff act.
	 */
	@Nullable CandidateBlockerCode safeguardingNow(SlotAssessment assessment) {
		SlotAssessment.Safeguarding needed = assessment.safeguarding();
		if (!assessment.found() || needed == null) {
			return null;
		}
		return SafeguardingGate.blocker(this.safeguarding
			.verdictsForNewWork(needed.serviceCode(), needed.recordedRiskTierCode(), needed.customerId(), needed.forPlacement(),
					List.of(assessment.providerId()))
			.get(assessment.providerId()));
	}

	/**
	 * A provider's standing for one slot ({@link #assessForSlot}).
	 * @param distanceMeters the rounded distance from the provider's search point, or null when not found
	 * @param skills the provider's skills of the service's category, with their levels
	 */
	record SlotAssessment(UUID providerId, boolean found, @Nullable String providerReference,
			@Nullable String displayName, List<CandidateBlockerCode> blockers, List<CandidateFlagCode> flags,
			boolean recommended, @Nullable Integer rank, @Nullable Integer distanceMeters,
			List<CandidateSearchView.Skill> skills, TargetSummary target, @Nullable Safeguarding safeguarding) {

		/** What the safeguarding clearance of an enhanced-tier slot is asked about. */
		record Safeguarding(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId,
				boolean forPlacement) {

		}

		static SlotAssessment notFound(UUID providerId, TargetSummary target) {
			return new SlotAssessment(providerId, false, null, null, List.of(), List.of(), false, null, null, List.of(),
					target, null);
		}

		/** The same assessment with these blockers. */
		SlotAssessment withBlockers(List<CandidateBlockerCode> newBlockers) {
			return new SlotAssessment(this.providerId, this.found, this.providerReference, this.displayName,
					List.copyOf(newBlockers), this.flags, this.recommended, this.rank, this.distanceMeters, this.skills,
					this.target, this.safeguarding);
		}

	}

	/**
	 * The blockers of a provider's time for an occurrence as they are now, in the caller's
	 * transaction and on its connection only: TIME_CONFLICT and WORK_LIMIT from their active holds and
	 * commitments, ALREADY_ON_OCCURRENCE from the occurrence's assignments. An assignment step calls it
	 * after the provider's work lock and the staffing record's lock, so what it finds stands until the
	 * step commits; the rest of the assessment ({@link #assessForSlot}) was made before the step's
	 * transaction.
	 * @param ignoredAssignment the assignment whose own blocks and presence are not counted, or null
	 */
	List<CandidateBlockerCode> timeBlockers(UUID providerId, UUID occurrenceId, Instant startsAt, Instant endsAt,
			@Nullable UUID ignoredAssignment) {
		AssignmentProperties.Market settings = this.markets.current().settings();
		ZoneId zone = this.markets.current().timeZone();
		Instant now = this.clock.instant();
		Window window = Window.of(startsAt, endsAt, zone, settings);
		List<BlockRow> theirs = this.blocks.findActive(List.of(providerId), window.readFrom(), window.readTo(), now)
			.stream()
			.filter(block -> !block.ownerId().equals(ignoredAssignment))
			.toList();
		List<CandidateBlockerCode> blockers = new ArrayList<>();
		if (theirs.stream()
			.anyMatch(block -> block.startsAt().isBefore(window.conflictUntil()) && block.blockedUntil().isAfter(startsAt))) {
			blockers.add(CandidateBlockerCode.TIME_CONFLICT);
		}
		if (overWorkLimit(theirs, startsAt, endsAt, window.firstDay(), window.lastDay(), window.firstWeek(),
				window.lastWeek(), zone, settings)) {
			blockers.add(CandidateBlockerCode.WORK_LIMIT);
		}
		boolean onOccurrence = this.assignments.forOccurrence(occurrenceId)
			.stream()
			.anyMatch(assignment -> assignment.providerId().equals(providerId) && !assignment.id().equals(ignoredAssignment)
					&& AssignmentStatus.valueOf(assignment.status()).holdsSlot());
		if (onOccurrence) {
			blockers.add(CandidateBlockerCode.ALREADY_ON_OCCURRENCE);
		}
		return List.copyOf(blockers);
	}

	/** The local days and ISO weeks (in the market's zone) a time touches, and the blocks to read for them. */
	private record Window(Instant conflictUntil, LocalDate firstDay, LocalDate lastDay, LocalDate firstWeek,
			LocalDate lastWeek, Instant readFrom, Instant readTo) {

		static Window of(Instant startsAt, Instant endsAt, ZoneId zone, AssignmentProperties.Market settings) {
			Instant conflictUntil = endsAt.plus(settings.travelBuffer());
			LocalDate firstDay = startsAt.atZone(zone).toLocalDate();
			LocalDate lastDay = endsAt.minusNanos(1).atZone(zone).toLocalDate();
			LocalDate firstWeek = firstDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			LocalDate lastWeek = lastDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			Instant readFrom = min(firstWeek.atStartOfDay(zone).toInstant(), startsAt);
			Instant readTo = max(lastWeek.plusWeeks(1).atStartOfDay(zone).toInstant(), conflictUntil);
			return new Window(conflictUntil, firstDay, lastDay, firstWeek, lastWeek, readFrom, readTo);
		}

	}

	private CandidateSearchView run(CandidateQuery query, Caller caller, Instant now, MarketSettings.Current market) {
		AssignmentProperties.Market settings = market.settings();
		int requestedRadius = (query.radiusMeters() != null) ? query.radiusMeters()
				: settings.candidateSearchDefaultRadiusMeters();
		if (requestedRadius > settings.candidateSearchMaxRadiusMeters()) {
			throw new InvalidAssignmentInputException("The radius is above the market's maximum.", "/radiusMeters",
					"out_of_range");
		}
		Resolved target = resolve(query.target(), market);
		int radius = settings.roundUp(requestedRadius);
		int defaultRadius = settings.roundUp(settings.candidateSearchDefaultRadiusMeters());
		RankingConfig.Active ranking = RankingConfig.activeAt(this.versions, now);

		List<SkillDefinition> skills = relevantSkills(target);
		@Nullable Integer minimumLevel = minimumLevel(query.minimumCertificationLevel(), skills);

		// The provider module's bulk read loads thousands of its entities; in their own read-only
		// transaction they stay out of the caller's persistence context and are gone when it ends.
		List<ProviderCandidateView> active = Objects.requireNonNull(this.ownReadOnlyTransaction
			.execute(status -> this.directory.findActiveInCategory(target.service().categoryCode())));
		Map<UUID, ProviderCandidateView> providers = new HashMap<>();
		for (ProviderCandidateView provider : active) {
			if (minimumLevel == null || certification(provider, skills).index() >= minimumLevel) {
				providers.put(provider.id(), provider);
			}
		}
		this.points.ensure(providers.keySet(), settings);
		Map<UUID, Integer> distances = new LinkedHashMap<>();
		for (RoundedDistance found : this.pointQueries.within(target.pin().latitude(), target.pin().longitude(), radius,
				settings.candidateDistanceRoundingMeters())) {
			if (providers.containsKey(found.providerId())) {
				distances.put(found.providerId(), found.roundedMeters());
			}
		}
		List<Assessed> assessed = assess(query, target, settings, ranking.content(), skills, providers, distances,
				radius, defaultRadius, now, null);

		Walk walk = new Walk(target, settings, caller);
		List<Assessed> listed = walkCandidates(assessed, query, walk);
		Set<UUID> recommended = recommend(assessed, ranking.content().recommendedCandidateCount(), walk);
		List<Candidate> candidates = new ArrayList<>();
		for (Assessed provider : listed) {
			candidates.add(candidate(provider, recommended.contains(provider.id()), candidates.size() + 1,
					walk.eligibility(provider.id())));
		}
		List<NotAssignable> notAssignable = query.includeNotAssignable() ? notAssignable(assessed, query.limit(), walk)
				: List.of();

		CandidateSearchView view = new CandidateSearchView(target.summary(), radius, ranking.ref(), now, candidates,
				notAssignable,
				caller.viewVettingDetails() ? List.of() : List.of(AssignmentWithheldSection.VETTING_DETAILS));
		// Every provider check has ended: only now does this transaction append to the AuditLog.
		if (target.requestTargetId() != null) {
			this.targets.countSearch(target.requestTargetId(), now);
		}
		record(view, caller, target);
		return view;
	}

	/**
	 * Counts and records the search under the staff user's lock (in its own transaction, which the
	 * caller starts), so concurrent searches of one user cannot all pass the last free slot.
	 */
	private void limitRate(UUID staffUserId, Instant now, AssignmentProperties.Market settings) {
		this.log.lock(staffUserId);
		Instant since = now.minus(RATE_PERIOD);
		List<Instant> recent = this.log.searchesSince(staffUserId, since);
		if (recent.size() >= settings.candidateSearchesPerStaffPerHour()) {
			Instant freed = recent.get(recent.size() - settings.candidateSearchesPerStaffPerHour()).plus(RATE_PERIOD);
			Duration wait = Duration.between(now, freed);
			throw new CandidateSearchRateLimitedException(wait.isNegative() ? Duration.ZERO : wait);
		}
		this.log.record(staffUserId, now, since);
	}

	/** The target, the service and the address the search is for. */
	/**
	 * @param forPlacement whether the work is a placement: the agreement's kind; true for a request,
	 * whose model the recorded target does not hold (fail closed, safeguarding only)
	 */
	private record Resolved(TargetSummary summary, ServiceView service, GeoPoint pin, @Nullable UUID customerId,
			List<String> recordedLanguages, @Nullable UUID requestTargetId, boolean forPlacement) {

		Instant startsAt() {
			return this.summary.startsAt();
		}

		Instant endsAt() {
			return this.summary.endsAt();
		}

	}

	private Resolved resolve(CandidateQuery.Target target, MarketSettings.Current market) {
		return switch (target) {
			case OccurrenceTarget occurrence -> resolveOccurrence(occurrence, false);
			case RequestTarget request -> resolveRequest(request, market);
		};
	}

	/**
	 * @param forAssignment whether a HELPER slot of a visit that has begun (ARRIVED, IN_PROGRESS) is
	 * accepted too, as assignments to it are (STATUS DOMAINS); a search is for visits not yet begun
	 */
	private Resolved resolveOccurrence(OccurrenceTarget target, boolean forAssignment) {
		OccurrenceView occurrence = this.agreements.occurrence(target.occurrenceId());
		SlotRow slot = slot(target);
		boolean begunHelper = forAssignment && slot.role().equals(AssignmentRole.HELPER.name())
				&& (occurrence.status() == OccurrenceStatus.ARRIVED || occurrence.status() == OccurrenceStatus.IN_PROGRESS);
		if (!OPEN_STATUSES.contains(occurrence.status()) && !begunHelper) {
			throw new InvalidAssignmentInputException("The occurrence is not open for assignment.",
					"/target/occurrenceId", "occurrence_not_open");
		}
		Optional<ServiceLocationView> location = this.agreements.serviceLocation(occurrence.agreementId());
		Optional<AgreedServiceView> agreed = this.agreements.agreedService(occurrence.agreementId());
		if (location.isEmpty() || agreed.isEmpty()) {
			throw new InvalidAssignmentInputException("The occurrence's service location is not known yet.",
					"/target/occurrenceId", "service_location_unknown");
		}
		ServiceView service = activeService(agreed.get().serviceCode(), "/target/occurrenceId");
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		UUID customerId = agreement.recipientCustomerId();
		if (slot.skillCode() != null && relevantSkills(service, slot.skillCode()).isEmpty()) {
			throw new InvalidAssignmentInputException("The slot's skill is not one of the service's category.",
					"/target/slotId", "unknown_skill");
		}
		TargetSummary summary = new TargetSummary(TargetType.OCCURRENCE, occurrence.id(), slot.id(), null,
				AssignmentRole.valueOf(slot.role()), slot.skillCode(), service.code(), agreed.get().riskTierCode(),
				occurrence.startsAt(), occurrence.endsAt(), occurrence.timeZone(), location.get().coverageZoneId());
		return new Resolved(summary, service, location.get().pin(), customerId, List.of(), null,
				agreement.kind() == AgreementKind.PLACEMENT);
	}

	/**
	 * The slot a search or an assignment is for: the named one, which must be a current slot of the
	 * occurrence's record, or without a name the record's LEAD. An occurrence without a stored record
	 * has only its default LEAD slot, whose ID is the occurrence's (RECORDS).
	 */
	private SlotRow slot(OccurrenceTarget target) {
		UUID occurrenceId = target.occurrenceId();
		List<SlotRow> slots = this.staffing.find(occurrenceId).isPresent() ? this.staffing.slots(occurrenceId)
				: List.of(new SlotRow(occurrenceId, occurrenceId, AssignmentRole.LEAD.name(), null, 0, null,
						this.clock.instant()));
		UUID wanted = target.slotId();
		return slots.stream()
			.filter(slot -> (wanted == null) ? slot.role().equals(AssignmentRole.LEAD.name()) : slot.id().equals(wanted))
			.findFirst()
			.orElseThrow(() -> new SlotNotFoundException(occurrenceId, (wanted != null) ? wanted : occurrenceId));
	}

	private Resolved resolveRequest(RequestTarget target, MarketSettings.Current market) {
		if (!target.startsAt().isBefore(target.endsAt())) {
			throw new InvalidAssignmentInputException("The end is not after the start.", "/target/endsAt",
					"not_after_start");
		}
		if (Duration.between(target.startsAt(), target.endsAt()).compareTo(ProviderAvailabilityQuery.MAX_WINDOW) > 0) {
			throw new InvalidAssignmentInputException("The time is longer than a search can answer for.",
					"/target/endsAt", "out_of_range");
		}
		TargetRow recorded = this.targets.find(target.requestId())
			.orElseThrow(() -> new InvalidAssignmentInputException(
					"Booking has not recorded this request for candidate searches.", "/target/requestId",
					"request_target_unknown"));
		if (!recorded.hasPin()) {
			throw new InvalidAssignmentInputException("The request's service address has no map pin.",
					"/target/requestId", "service_location_unknown");
		}
		ServiceView service = activeService(recorded.serviceCode(), "/target/requestId");
		if (target.skillCode() != null && relevantSkills(service, target.skillCode()).isEmpty()) {
			throw new InvalidAssignmentInputException("The skill is not one of the service's category.",
					"/target/skillCode", "unknown_skill");
		}
		TargetSummary summary = new TargetSummary(TargetType.REQUEST, null, null, target.requestId(),
				AssignmentRole.LEAD, target.skillCode(), service.code(), recorded.riskTierCode(), target.startsAt(),
				target.endsAt(), market.timeZone(), recorded.coverageZoneId());
		GeoPoint pin = new GeoPoint(Objects.requireNonNull(recorded.pinLatitude()),
				Objects.requireNonNull(recorded.pinLongitude()));
		return new Resolved(summary, service, pin, recorded.customerId(), recorded.languageCodes(), recorded.id(), true);
	}

	private ServiceView activeService(String code, String pointer) {
		try {
			return this.catalogue.getActiveService(code);
		}
		catch (ServiceNotFoundException ex) {
			throw new InvalidAssignmentInputException("The service is not active in the market.", pointer,
					"unknown_service");
		}
	}

	/**
	 * Whether a skill is one of the market's skills in the category of an active service (a team
	 * slot's skill).
	 */
	boolean isSkillOfService(String serviceCode, String skillCode) {
		return !relevantSkills(activeService(serviceCode, "/slots"), skillCode).isEmpty();
	}

	/** The skills the CERTIFICATION component and the minimum level look at. */
	private List<SkillDefinition> relevantSkills(Resolved target) {
		return relevantSkills(target.service(), target.summary().skillCode());
	}

	/** The named skill if it is of the service's category, else every skill of the category. */
	private List<SkillDefinition> relevantSkills(ServiceView service, @Nullable String skillCode) {
		List<SkillDefinition> relevant = new ArrayList<>();
		for (SkillDefinition skill : this.eligibility.requirements().skills()) {
			if (skill.categoryCode().equals(service.categoryCode())
					&& (skillCode == null || skill.code().equals(skillCode))) {
				relevant.add(skill);
			}
		}
		return relevant;
	}

	/** The index of the minimum level in its skill's levels, lowest first; null when none is asked. */
	private static @Nullable Integer minimumLevel(@Nullable String code, List<SkillDefinition> skills) {
		if (code == null) {
			return null;
		}
		for (SkillDefinition skill : skills) {
			List<CertificationLevel> levels = skill.certificationLevels();
			for (int i = 0; i < levels.size(); i++) {
				if (levels.get(i).code().equals(code)) {
					return i;
				}
			}
		}
		throw new InvalidAssignmentInputException("The certification level is not one of the skill's levels.",
				"/minimumCertificationLevel", "unknown_certification_level");
	}

	/** A provider's highest level in the relevant skills: its index and how many levels the skill has. */
	private record Certification(int index, int levels) {

		static final Certification NONE = new Certification(-1, 0);

		BigDecimal value() {
			if (this.index < 0) {
				return BigDecimal.ZERO;
			}
			if (this.levels <= 1) {
				return BigDecimal.ONE;
			}
			return BigDecimal.valueOf(this.index).divide(BigDecimal.valueOf(this.levels - 1L), 4, RoundingMode.HALF_UP);
		}

	}

	private static Certification certification(ProviderCandidateView provider, List<SkillDefinition> skills) {
		Certification best = Certification.NONE;
		for (ProviderCandidateView.Skill held : provider.skills()) {
			for (SkillDefinition skill : skills) {
				if (!skill.code().equals(held.skillCode()) || held.certificationLevel() == null) {
					continue;
				}
				List<CertificationLevel> levels = skill.certificationLevels();
				for (int i = 0; i < levels.size(); i++) {
					if (levels.get(i).code().equals(held.certificationLevel()) && i > best.index()) {
						best = new Certification(i, levels.size());
					}
				}
			}
		}
		return best;
	}

	/** A provider within the radius, with everything the bulk reads say about them. */
	private record Assessed(ProviderCandidateView provider, int distance, boolean inCoverage, Availability availability,
			CandidateLanguageMatch languageMatch, Workload workload, Continuity continuity, @Nullable Rating rating,
			List<CandidateFlagCode> flags, List<Blocker> blockers, BigDecimal score,
			List<ScoreComponent> components, List<CandidateSearchView.Skill> skills) {

		UUID id() {
			return this.provider.id();
		}

	}

	private List<Assessed> assess(CandidateQuery query, Resolved target, AssignmentProperties.Market settings,
			RankingConfig.Content ranking, List<SkillDefinition> skills, Map<UUID, ProviderCandidateView> providers,
			Map<UUID, Integer> distances, int radius, int defaultRadius, Instant now, @Nullable UUID ignoredAssignment) {
		List<UUID> ids = List.copyOf(distances.keySet());
		if (ids.isEmpty()) {
			return List.of();
		}
		Instant startsAt = target.startsAt();
		Instant endsAt = target.endsAt();
		Instant conflictUntil = endsAt.plus(settings.travelBuffer());
		ZoneId marketZone = this.markets.current().timeZone();
		ZoneId targetZone = target.summary().timeZone();
		LocalDate firstDay = startsAt.atZone(marketZone).toLocalDate();
		LocalDate lastDay = endsAt.minusNanos(1).atZone(marketZone).toLocalDate();
		LocalDate firstWeek = firstDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		LocalDate lastWeek = lastDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		LocalDate targetDay = startsAt.atZone(targetZone).toLocalDate();
		Instant dayStart = targetDay.atStartOfDay(targetZone).toInstant();
		Instant dayEnd = targetDay.plusDays(1).atStartOfDay(targetZone).toInstant();
		Instant readFrom = min(min(firstWeek.atStartOfDay(marketZone).toInstant(), dayStart), startsAt);
		Instant readTo = max(max(lastWeek.plusWeeks(1).atStartOfDay(marketZone).toInstant(), dayEnd), conflictUntil);

		Map<UUID, ProviderAvailabilityMatch> calendars = new HashMap<>();
		for (ProviderAvailabilityMatch match : this.availability.availability(ids, startsAt, endsAt)) {
			calendars.put(match.providerId(), match);
		}
		Map<UUID, List<BlockRow>> blocksOf = new HashMap<>();
		for (BlockRow block : this.blocks.findActive(ids, readFrom, readTo, now)) {
			// An assignment re-checked at a later step does not conflict with its own hold.
			if (block.ownerId().equals(ignoredAssignment)) {
				continue;
			}
			blocksOf.computeIfAbsent(block.providerId(), id -> new ArrayList<>()).add(block);
		}
		Map<UUID, RatingSummary> ratingOf = new HashMap<>();
		this.ratings.orderedStream().forEach(source -> ratingOf.putAll(source.summaries(ids)));
		Set<UUID> blocked = new HashSet<>();
		Set<UUID> preferred = new HashSet<>();
		if (target.customerId() != null) {
			UUID customerId = target.customerId();
			this.householdBlocks.orderedStream().forEach(source -> blocked.addAll(source.blockedProviders(customerId, ids)));
			this.preferences.orderedStream().forEach(source -> preferred.addAll(source.preferredProviders(customerId, ids)));
		}
		// Fail-closed: the recorded tier (booking's, or the agreement's snapshot) and the catalogue's
		// current tier for the service must both be exempt, or the visit needs a meet-and-greet.
		Set<UUID> onOccurrence = new HashSet<>();
		Set<UUID> respondedBefore = new HashSet<>();
		if (target.summary().occurrenceId() != null) {
			for (AssignmentRow assignment : this.assignments.forOccurrence(target.summary().occurrenceId())) {
				if (assignment.id().equals(ignoredAssignment)) {
					continue;
				}
				switch (AssignmentStatus.valueOf(assignment.status())) {
					case CANDIDATE_IDENTIFIED, OFFERED, AWAITING_RESPONSE, ACCEPTED ->
						onOccurrence.add(assignment.providerId());
					case DECLINED, EXPIRED, RELEASED -> respondedBefore.add(assignment.providerId());
					case CANCELLED -> {
					}
				}
			}
		}
		boolean enhanced = this.markets.needsMeetAndGreet(target.summary().riskTierCode(),
				target.service().riskTier().code());
		// The safeguarding clearance of every provider, for the household (support.yaml CLEARANCE),
		// fail-closed: asked in one call for the whole search.
		Map<UUID, SafeguardingClearanceSource.Verdict> clearance = enhanced
				? this.safeguarding.verdictsForNewWork(target.service().code(), target.summary().riskTierCode(),
						target.customerId(), target.forPlacement(), ids) : Map.of();
		List<String> languages = query.languageCodes().isEmpty() ? target.recordedLanguages() : query.languageCodes();

		List<Assessed> assessed = new ArrayList<>();
		for (UUID id : ids) {
			ProviderCandidateView provider = providers.get(id);
			int distance = distances.get(id);
			List<BlockRow> theirs = blocksOf.getOrDefault(id, List.of());
			ProviderAvailabilityMatch calendar = calendars.get(id);

			List<Blocker> blockers = new ArrayList<>();
			theirs.stream()
				.filter(block -> block.startsAt().isBefore(conflictUntil) && block.blockedUntil().isAfter(startsAt))
				.findFirst()
				.ifPresent(block -> blockers.add(new Blocker(CandidateBlockerCode.TIME_CONFLICT, List.of(), span(block))));
			if (calendar != null && calendar.onLeave()) {
				blockers.add(new Blocker(CandidateBlockerCode.ON_LEAVE, List.of(), null));
			}
			if (overWorkLimit(theirs, startsAt, endsAt, firstDay, lastDay, firstWeek, lastWeek, marketZone, settings)) {
				blockers.add(new Blocker(CandidateBlockerCode.WORK_LIMIT, List.of(), null));
			}
			if (blocked.contains(id)) {
				blockers.add(new Blocker(CandidateBlockerCode.HOUSEHOLD_BLOCK, List.of(), null));
			}
			if (onOccurrence.contains(id)) {
				blockers.add(new Blocker(CandidateBlockerCode.ALREADY_ON_OCCURRENCE, List.of(), null));
			}
			if (enhanced) {
				// Fail-closed: a provider without a verdict is not cleared.
				CandidateBlockerCode unmet = SafeguardingGate.blocker(clearance.getOrDefault(id,
						SafeguardingClearanceSource.Verdict.REQUIREMENT_NOT_MET));
				if (unmet != null) {
					blockers.add(new Blocker(unmet, List.of(), null));
				}
			}

			boolean inCoverage = target.summary().serviceZoneId() != null
					&& provider.coverageZoneIds().contains(target.summary().serviceZoneId());
			boolean withinCalendar = calendar != null && calendar.coversWindow();
			CandidateLanguageMatch languageMatch = languages.isEmpty() ? CandidateLanguageMatch.NOT_REQUESTED
					: provider.languages().stream().anyMatch(languages::contains) ? CandidateLanguageMatch.MATCH
							: CandidateLanguageMatch.NO_MATCH;
			List<CandidateFlagCode> flags = new ArrayList<>();
			if (!inCoverage) {
				flags.add(CandidateFlagCode.OUTSIDE_COVERAGE);
			}
			if (distance > defaultRadius) {
				flags.add(CandidateFlagCode.BEYOND_RADIUS);
			}
			if (!withinCalendar) {
				flags.add(CandidateFlagCode.OUTSIDE_AVAILABILITY);
			}
			if (languageMatch == CandidateLanguageMatch.NO_MATCH) {
				flags.add(CandidateFlagCode.LANGUAGE_MISMATCH);
			}
			if (respondedBefore.contains(id)) {
				flags.add(CandidateFlagCode.RESPONDED_BEFORE);
			}

			Instant targetDayStart = firstDay.atStartOfDay(marketZone).toInstant();
			Instant targetDayEnd = firstDay.plusDays(1).atStartOfDay(marketZone).toInstant();
			Instant weekStart = firstWeek.atStartOfDay(marketZone).toInstant();
			Instant weekEnd = firstWeek.plusWeeks(1).atStartOfDay(marketZone).toInstant();
			int dayMinutes = minutes(theirs, targetDayStart, targetDayEnd);
			int jobsOnDay = (int) theirs.stream()
				.filter(block -> block.startsAt().isBefore(targetDayEnd) && block.endsAt().isAfter(targetDayStart))
				.count();
			int weekMinutes = minutes(theirs, weekStart, weekEnd);
			Workload workload = new Workload(dayMinutes, jobsOnDay, weekMinutes, settings.maxAssignedMinutesPerDay(),
					settings.maxAssignedMinutesPerWeek());
			boolean isPreferred = preferred.contains(id);
			Continuity continuity = new Continuity(0, null, isPreferred);
			RatingSummary summary = ratingOf.get(id);
			Rating rating = (summary != null)
					? new Rating(summary.average(), summary.countBandMin(), summary.countBandMax()) : null;
			List<TimeBlockSpan> dayBlocks = theirs.stream()
				.filter(block -> block.startsAt().isBefore(dayEnd) && block.blockedUntil().isAfter(dayStart))
				.map(CandidateSearch::span)
				.toList();

			// OPEN-QUESTION (P1.C0-C, Q4; https://github.com/zekariass/home-service/pull/50): the
			// component formulas below are placeholders the design leaves open (RankingConfig holds
			// only the weights and the neutral values). Each value is from 0 to 1.
			Map<RankingFactor, BigDecimal> values = new EnumMap<>(RankingFactor.class);
			// DISTANCE: linear, 1 at the search point, 0 at the (rounded) radius, as the contract says.
			values.put(RankingFactor.DISTANCE, BigDecimal.ONE
				.subtract(BigDecimal.valueOf(distance).divide(BigDecimal.valueOf(radius), 4, RoundingMode.HALF_UP))
				.max(BigDecimal.ZERO));
			// CONTINUITY (Q4 placeholder): 1 for the customer's preferred provider, else 0; previous
			// visits count once P1.C1b records assignments.
			values.put(RankingFactor.CONTINUITY, isPreferred ? BigDecimal.ONE : BigDecimal.ZERO);
			// RATING (Q4 placeholder): the published average on a 1 to 5 scale mapped linearly to 0 to 1,
			// (average - 1) / 4; the configured neutral value without a published rating.
			values.put(RankingFactor.RATING, (summary != null)
					? summary.average().subtract(BigDecimal.ONE).divide(FOUR, 4, RoundingMode.HALF_UP)
					: ranking.neutralRating());
			// WORKLOAD (Q4 placeholder): linear in the week's held and committed minutes, 1 with none,
			// 0 at the weekly limit or above.
			int maxWeek = settings.maxAssignedMinutesPerWeek();
			values.put(RankingFactor.WORKLOAD, BigDecimal.ONE.subtract(
					BigDecimal.valueOf(Math.min(weekMinutes, maxWeek)).divide(BigDecimal.valueOf(maxWeek), 4,
							RoundingMode.HALF_UP)));
			// CERTIFICATION (Q4 placeholder): the provider's highest level in the relevant skills as its
			// position among the skill's levels, lowest 0 and highest 1 (1 for a one-level skill, 0
			// without a level).
			values.put(RankingFactor.CERTIFICATION, certification(provider, skills).value());
			values.put(RankingFactor.LANGUAGE, switch (languageMatch) {
				case MATCH -> BigDecimal.ONE;
				case NO_MATCH -> BigDecimal.ZERO;
				case NOT_REQUESTED -> ranking.neutralLanguage();
			});
			List<ScoreComponent> components = new ArrayList<>();
			BigDecimal score = BigDecimal.ZERO;
			for (RankingFactor factor : RankingFactor.values()) {
				BigDecimal value = values.get(factor).setScale(2, RoundingMode.HALF_UP);
				BigDecimal weight = ranking.weight(factor);
				components.add(new ScoreComponent(factor, value, weight));
				score = score.add(weight.multiply(value));
			}
			List<CandidateSearchView.Skill> categorySkills = provider.skills()
				.stream()
				.filter(skill -> skill.categoryCode().equals(target.service().categoryCode()))
				.map(skill -> new CandidateSearchView.Skill(skill.skillCode(), skill.certificationLevel()))
				.toList();
			assessed.add(new Assessed(provider, distance, inCoverage, new Availability(withinCalendar, dayBlocks),
					languageMatch, workload, continuity, rating, flags, blockers, score.setScale(2, RoundingMode.HALF_UP),
					components, categorySkills));
		}
		return assessed;
	}

	/**
	 * Whether the target's time would take the provider over the daily or weekly limit, on any
	 * local day or ISO week it touches in the market's time zone (Q5).
	 */
	private static boolean overWorkLimit(List<BlockRow> theirs, Instant startsAt, Instant endsAt, LocalDate firstDay,
			LocalDate lastDay, LocalDate firstWeek, LocalDate lastWeek, ZoneId zone,
			AssignmentProperties.Market settings) {
		for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
			Instant from = day.atStartOfDay(zone).toInstant();
			Instant to = day.plusDays(1).atStartOfDay(zone).toInstant();
			if (minutes(theirs, from, to) + overlapMinutes(startsAt, endsAt, from, to) > settings
				.maxAssignedMinutesPerDay()) {
				return true;
			}
		}
		for (LocalDate week = firstWeek; !week.isAfter(lastWeek); week = week.plusWeeks(1)) {
			Instant from = week.atStartOfDay(zone).toInstant();
			Instant to = week.plusWeeks(1).atStartOfDay(zone).toInstant();
			if (minutes(theirs, from, to) + overlapMinutes(startsAt, endsAt, from, to) > settings
				.maxAssignedMinutesPerWeek()) {
				return true;
			}
		}
		return false;
	}

	/** Minutes of these blocks within {@code [from, to)}, without their buffers. */
	static int minutes(Collection<BlockRow> blocks, Instant from, Instant to) {
		long total = 0;
		for (BlockRow block : blocks) {
			total += overlapMinutes(block.startsAt(), block.endsAt(), from, to);
		}
		return (int) total;
	}

	static long overlapMinutes(Instant startsAt, Instant endsAt, Instant from, Instant to) {
		Instant start = max(startsAt, from);
		Instant end = min(endsAt, to);
		return end.isAfter(start) ? Duration.between(start, end).toMinutes() : 0;
	}

	private static Instant min(Instant a, Instant b) {
		return a.isBefore(b) ? a : b;
	}

	private static Instant max(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}

	static TimeBlockSpan span(BlockRow block) {
		return new TimeBlockSpan(TimeBlockKind.valueOf(block.kind()), block.startsAt(), block.endsAt(),
				block.blockedUntil());
	}

	private static final Comparator<Assessed> BY_SCORE = Comparator.comparing(Assessed::score)
		.reversed()
		.thenComparingInt(Assessed::distance)
		.thenComparingInt(provider -> provider.workload().assignedMinutesInWeek())
		.thenComparing(Assessed::id);

	private static final Comparator<Assessed> BY_DISTANCE = Comparator.comparingInt(Assessed::distance)
		.thenComparing(Comparator.comparing(Assessed::score).reversed())
		.thenComparingInt(provider -> provider.workload().assignedMinutesInWeek())
		.thenComparing(Assessed::id);

	/** The per-provider checks, each run at most once per search. */
	private final class Walk {

		/**
		 * How many providers' checks run together, ahead of the walk: a few more than the pool has
		 * threads, so a batch keeps them busy, and few enough that a walk which stops early (its list
		 * is full) has not checked many it did not need.
		 */
		private static final int BATCH = ProviderChecks.THREADS * 2;

		private final Resolved target;

		private final AssignmentProperties.Market settings;

		private final ProviderAccess access;

		private final @Nullable Actor viewer;

		private final Map<UUID, Boolean> usable = new HashMap<>();

		private final Map<UUID, Boolean> pointCurrent = new HashMap<>();

		private final Map<UUID, Optional<ProviderEligibilityView>> checked = new HashMap<>();

		private boolean requirementsMissing;

		Walk(Resolved target, AssignmentProperties.Market settings, Caller caller) {
			this.target = target;
			this.settings = settings;
			this.access = new ProviderAccess(false, false, false, false, caller.viewVettingDetails(), false, false);
			this.viewer = caller.viewVettingDetails() ? Actor.staff(caller.staffUserId().toString()) : null;
		}

		/**
		 * Runs the checks, in parallel, for the next providers of this ordering from {@code from} on
		 * that the walk may need and has not checked yet, unless provider {@code from} is checked
		 * already.
		 */
		void prefetch(List<Assessed> ordered, int from, Predicate<Assessed> needs) {
			if (this.requirementsMissing || this.checked.containsKey(ordered.get(from).id())) {
				return;
			}
			List<UUID> ids = new ArrayList<>();
			for (int index = from; index < ordered.size() && ids.size() < BATCH; index++) {
				Assessed provider = ordered.get(index);
				if (!this.checked.containsKey(provider.id()) && needs.test(provider)) {
					ids.add(provider.id());
				}
			}
			if (ids.isEmpty()) {
				return;
			}
			Map<UUID, ProviderChecks.Outcome> outcomes = CandidateSearch.this.checks.check(ids,
					this.target.service().code(), this.access, this.viewer,
					this.settings.providerSearchPointMinOffsetMeters(), this.settings.providerSearchPointMaxOffsetMeters());
			outcomes.forEach((id, outcome) -> {
				if (outcome.requirementsMissing()) {
					this.requirementsMissing = true;
				}
				if (outcome.providerGone()) {
					this.usable.put(id, false);
				}
				this.pointCurrent.put(id, outcome.pointCurrent());
				this.checked.put(id, Optional.ofNullable(outcome.eligibility()));
			});
		}

		/**
		 * Whether the provider's search point is current, so their listed distance stands. A point the
		 * prefetch found current is; any other is reconciled here, which may redraw it.
		 */
		boolean usable(UUID providerId) {
			return this.usable.computeIfAbsent(providerId,
					id -> Boolean.TRUE.equals(this.pointCurrent.get(id))
							|| CandidateSearch.this.points.reconcile(id, this.settings) == SearchPoints.Usability.USABLE);
		}

		/**
		 * The provider module's eligibility for the service, as the caller may see it; empty when
		 * the service's risk tier has no requirement set, so nobody is eligible (provider Q4).
		 */
		Optional<ProviderEligibilityView> eligibility(UUID providerId) {
			if (this.requirementsMissing) {
				return Optional.empty();
			}
			return this.checked.computeIfAbsent(providerId, id -> {
				try {
					return Optional.of(CandidateSearch.this.eligibility.check(id, this.target.service().code(),
							this.access, this.viewer));
				}
				catch (ProviderInvalidInputException ex) {
					this.requirementsMissing = true;
					return Optional.empty();
				}
			});
		}

		boolean eligible(UUID providerId) {
			return eligibility(providerId).map(ProviderEligibilityView::eligible).orElse(false);
		}

	}

	private static List<Assessed> walkCandidates(List<Assessed> assessed, CandidateQuery query, Walk walk) {
		List<Assessed> ordered = new ArrayList<>(assessed);
		ordered.sort(query.sort() == CandidateSort.DISTANCE ? BY_DISTANCE : BY_SCORE);
		Predicate<Assessed> listable = provider -> provider.blockers().isEmpty()
				&& (!query.onlyUnflagged() || provider.flags().isEmpty());
		List<Assessed> listed = new ArrayList<>();
		for (int index = 0; index < ordered.size() && listed.size() < query.limit(); index++) {
			Assessed provider = ordered.get(index);
			if (!listable.test(provider)) {
				continue;
			}
			walk.prefetch(ordered, index, listable);
			if (walk.usable(provider.id()) && walk.eligible(provider.id())) {
				listed.add(provider);
			}
		}
		return listed;
	}

	/** The best-scored assignable candidates without flags, whatever the list's sort and limit. */
	private static Set<UUID> recommend(List<Assessed> assessed, int count, Walk walk) {
		List<Assessed> ordered = new ArrayList<>(assessed);
		ordered.sort(BY_SCORE);
		Predicate<Assessed> recommendable = provider -> provider.blockers().isEmpty() && provider.flags().isEmpty();
		Set<UUID> recommended = new HashSet<>();
		for (int index = 0; index < ordered.size() && recommended.size() < count; index++) {
			Assessed provider = ordered.get(index);
			if (!recommendable.test(provider)) {
				continue;
			}
			walk.prefetch(ordered, index, recommendable);
			if (walk.usable(provider.id()) && walk.eligible(provider.id())) {
				recommended.add(provider.id());
			}
		}
		return recommended;
	}

	private static List<NotAssignable> notAssignable(List<Assessed> assessed, int limit, Walk walk) {
		List<Assessed> ordered = new ArrayList<>(assessed);
		ordered.sort(Comparator.comparingInt(Assessed::distance).thenComparing(Assessed::id));
		List<NotAssignable> listed = new ArrayList<>();
		for (int index = 0; index < ordered.size() && listed.size() < limit; index++) {
			Assessed provider = ordered.get(index);
			boolean bulkBlocked = !provider.blockers().isEmpty();
			// Only a provider the walk already checked is asked for eligibility here, unless a bulk
			// blocker lists them anyway (class documentation).
			boolean metIneligible = walk.checked.containsKey(provider.id()) && !walk.eligible(provider.id());
			boolean requirementsMissing = walk.requirementsMissing;
			if (!bulkBlocked && !metIneligible && !requirementsMissing) {
				continue;
			}
			if (bulkBlocked) {
				walk.prefetch(ordered, index, other -> !other.blockers().isEmpty());
			}
			if (!walk.usable(provider.id())) {
				continue;
			}
			List<Blocker> blockers = new ArrayList<>();
			Optional<ProviderEligibilityView> eligibility = walk.eligibility(provider.id());
			if (eligibility.isEmpty() || !eligibility.get().eligible()) {
				List<EligibilityReason> reasons = eligibility.map(ProviderEligibilityView::reasons).orElse(List.of());
				blockers.add(new Blocker(CandidateBlockerCode.PROVIDER_NOT_ELIGIBLE, reasons, null));
			}
			blockers.addAll(provider.blockers());
			if (blockers.isEmpty()) {
				continue;
			}
			listed.add(new NotAssignable(provider.id(), provider.provider().reference(),
					provider.provider().firstName(), provider.distance(), blockers));
		}
		return listed;
	}

	private static Candidate candidate(Assessed provider, boolean recommended, int rank,
			Optional<ProviderEligibilityView> eligibility) {
		return new Candidate(provider.id(), provider.provider().reference(), provider.provider().firstName(),
				provider.provider().homeZoneId(), provider.distance(), provider.inCoverage(), provider.availability(),
				provider.skills(), provider.provider().languages(), provider.languageMatch(), provider.workload(),
				provider.continuity(), provider.rating(),
				eligibility.map(ProviderEligibilityView::eligibleUntil).orElse(null), provider.flags(), recommended, rank,
				provider.score(), provider.components());
	}

	/** The AuditLog entry of the search: who, the target, the radius and the IDs of both lists. */
	private void record(CandidateSearchView view, Caller caller, Resolved target) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("targetType", target.summary().type().name());
		details.put("radiusMeters", view.radiusMeters());
		details.put("rankingConfigVersion", view.rankingConfigVersion());
		details.put("candidates", view.candidates().stream().map(candidate -> candidate.providerId().toString()).toList());
		details.put("notAssignable",
				view.notAssignable().stream().map(provider -> provider.providerId().toString()).toList());
		boolean occurrence = target.summary().type() == TargetType.OCCURRENCE;
		UUID targetId = Objects.requireNonNull(
				occurrence ? target.summary().occurrenceId() : target.summary().requestId());
		this.audit.append(new AuditRecord(Actor.staff(caller.staffUserId().toString()), SEARCH_ACTION,
				occurrence ? OCCURRENCE_TARGET_TYPE : REQUEST_TARGET_TYPE, targetId.toString(), MarketScope.require(),
				details));
	}

}
