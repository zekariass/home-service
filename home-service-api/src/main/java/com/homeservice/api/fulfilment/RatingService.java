package com.homeservice.api.fulfilment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.assignment.AssignmentEndReason;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.AssignmentStatus;
import com.homeservice.api.assignment.StaffingNotFoundException;
import com.homeservice.api.assignment.StaffingService;
import com.homeservice.api.assignment.StaffingView;
import com.homeservice.api.fulfilment.FulfilmentIdempotency.Replay;
import com.homeservice.api.fulfilment.FulfilmentIdempotency.Run;
import com.homeservice.api.fulfilment.persistence.FulfilmentQueries;
import com.homeservice.api.fulfilment.persistence.RatingEntity;
import com.homeservice.api.fulfilment.persistence.RatingQueries;
import com.homeservice.api.fulfilment.persistence.RatingRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Ratings and feedback (fulfilment.yaml RATINGS AND FEEDBACK; Design §6.7, §7.2, §12.1): the
 * recipient customer rates a COMPLETED visit once, within the market's rating window; staff with
 * {@code fulfilment.view-ratings} read ratings with their feedback and, with
 * {@code fulfilment.moderate-ratings}, hide or restore them; a provider sees only their published
 * summary ({@link RatingSummaries}). Feedback is personal data: it is stored on the rating only (where
 * it can be erased), and never logged, put in an event, the StatusHistory or the AuditLog.
 * <p>
 * Lock order (package-info): the providers' rating-summary locks (R), in ascending ID order, then the
 * visit row (V) for a new rating or the rating row for a moderation, then the StatusHistory and the
 * AuditLog; a publication timer is scheduled last, and its insert never waits (see
 * {@link RatingSummaries}).
 * <p>
 * OPEN-QUESTION (P1.E0-C, Q11, Q12, Q13, Q19; https://github.com/zekariass/home-service/pull/46): the
 * scale (1 to 5), the aspects, the window, that the recipient with an account rates (or, decided in
 * Q19, the payer of a gift to someone without one), once and without edits, that a rating counts for the lead and the helpers recorded present, and the summary's
 * privacy values are the contract's placeholders, set per market and labelled ILLUSTRATIVE.
 */
@Service
public class RatingService {

	static final String SOURCE = "fulfilment";

	static final String CREATE_OPERATION = "createMyVisitRating";

	private static final Set<AssignmentEndReason> ENDED_WITH_OCCURRENCE = Set.of(AssignmentEndReason.OCCURRENCE_ENDED);

	private final AgreementService agreements;

	private final StaffingService staffing;

	private final ProviderSelfService providers;

	private final VisitRecipients recipients;

	private final VisitRepository visits;

	private final RatingRepository ratings;

	private final RatingQueries queries;

	private final FulfilmentQueries visitQueries;

	private final RatingSummaries summaries;

	private final VisitSettings settings;

	private final FulfilmentIdempotency idempotency;

	private final VisitSteps steps;

	private final StatusHistory history;

	private final AuditLog audit;

	private final TransactionTemplate transaction;

	private final TransactionTemplate outside;

	RatingService(AgreementService agreements, StaffingService staffing, ProviderSelfService providers,
			VisitRecipients recipients, VisitRepository visits, RatingRepository ratings, RatingQueries queries,
			FulfilmentQueries visitQueries, RatingSummaries summaries, VisitSettings settings,
			FulfilmentIdempotency idempotency, VisitSteps steps, StatusHistory history, AuditLog audit,
			PlatformTransactionManager transactionManager) {
		this.agreements = agreements;
		this.staffing = staffing;
		this.providers = providers;
		this.recipients = recipients;
		this.visits = visits;
		this.ratings = ratings;
		this.queries = queries;
		this.visitQueries = visitQueries;
		this.summaries = summaries;
		this.settings = settings;
		this.idempotency = idempotency;
		this.steps = steps;
		this.history = history;
		this.audit = audit;
		this.transaction = new TransactionTemplate(transactionManager);
		this.outside = new TransactionTemplate(transactionManager);
		this.outside.setReadOnly(true);
		this.outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/**
	 * The rating of a COMPLETED visit by its recipient customer, or by the payer of a gift to someone
	 * without an account (Q19) ({@code createMyVisitRating}), once, within
	 * the market's rating window, with the Idempotency-Key: a retry with the same key and body returns
	 * the rating the first request made.
	 * @param customerId the signed-in customer (their identity account ID)
	 * @param aspects the aspect scores, each code one of the market's rating aspects, at most once
	 * @param feedback free text, never logged
	 * @throws OccurrenceNotFoundException if the occurrence is not one the customer pays for or
	 * receives, or belongs to a business agreement
	 * @throws AccessNotPermittedException for the payer of a gift to another account
	 * @throws InvalidFulfilmentInputException for a score out of range or an aspect the market does
	 * not rate
	 * @throws FulfilmentStateConflictException if the visit is not COMPLETED, is past the window, or
	 * is rated already
	 */
	public CustomerRatingView create(UUID customerId, UUID occurrenceId, int overall, List<RatingAspect> aspects,
			@Nullable String feedback, String key, String path) {
		requireRater(customerId, occurrenceId);
		List<RatingAspect> scores = validScores(overall, aspects);
		List<@Nullable String> fields = new ArrayList<>();
		fields.add(Integer.toString(overall));
		scores.forEach(aspect -> fields.add(aspect.code() + "=" + aspect.score()));
		fields.add(feedback);
		FulfilmentIdempotency.Start start = this.idempotency
			.start(new FulfilmentIdempotency.Request(customerId, CREATE_OPERATION, key, "POST", path, fields));
		if (start instanceof Replay replay) {
			FulfilmentRefusalReplayException refusal = replay.refusal();
			if (refusal != null) {
				throw refusal;
			}
			return mine(customerId, occurrenceId);
		}
		Run run = (Run) start;
		try {
			List<UUID> rated = ratedProviders(occurrenceId);
			VisitSteps.concurrent(() -> this.transaction.execute(status -> {
				write(customerId, occurrenceId, overall, scores, feedback, rated);
				this.idempotency.complete(run, 201, occurrenceId);
				return Boolean.TRUE;
			}));
		}
		catch (RuntimeException ex) {
			this.idempotency.settle(run, ex);
			throw ex;
		}
		return mine(customerId, occurrenceId);
	}

	private void write(UUID customerId, UUID occurrenceId, int overall, List<RatingAspect> scores,
			@Nullable String feedback, List<UUID> rated) {
		// The rater was checked before this transaction (requireRater); the status is read again in it,
		// joined, never in a transaction of its own, which would hold a second connection per request.
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		if (occurrence.status() != OccurrenceStatus.COMPLETED) {
			throw new FulfilmentStateConflictException("no rating in " + occurrence.status());
		}
		Instant now = this.steps.now();
		// (R), then (V).
		this.summaries.lock(rated);
		VisitEntity visit = this.visits.lockByOccurrenceId(occurrenceId)
			.orElseThrow(() -> new FulfilmentStateConflictException("no visit record"));
		Instant completedAt = visit.getCompletedAt();
		if (completedAt == null) {
			throw new FulfilmentStateConflictException("visit not completed");
		}
		if (now.isAfter(completedAt.plus(this.settings.current().ratingWindow()))) {
			throw new FulfilmentStateConflictException("rating window closed");
		}
		if (this.ratings.findByOccurrenceId(occurrenceId).isPresent()) {
			throw new FulfilmentStateConflictException("visit already rated");
		}
		RatingEntity rating = this.ratings
			.saveAndFlush(new RatingEntity(visit.id(), occurrenceId, customerId, overall, feedback, now, completedAt));
		this.queries.insertAspects(rating.id(), scores.stream()
			.map(aspect -> new RatingQueries.AspectScore(aspect.code(), aspect.score()))
			.toList());
		this.queries.insertProviders(rating.id(), rated);
		this.history.recordTransition(StatusChange.created(FulfilmentRecords.RATING, rating.id(), MarketScope.require(),
				RatingVisibility.VISIBLE, "RATE", Actor.customer(customerId.toString()), SOURCE, null, now));
		rated.forEach(providerId -> this.summaries.changed(providerId, now));
	}

	/**
	 * The customer's own rating of the visit ({@code getMyVisitRating}), also when hidden.
	 * @throws RatingNotFoundException if there is none, or the occurrence is not the customer's
	 */
	@Transactional(readOnly = true)
	public CustomerRatingView mine(UUID customerId, UUID occurrenceId) {
		RatingEntity rating = this.ratings.findByOccurrenceId(occurrenceId)
			.filter(found -> found.getCustomerId().equals(customerId))
			.orElseThrow(RatingNotFoundException::new);
		return new CustomerRatingView(rating.id(), rating.getOccurrenceId(), rating.getOverall(),
				aspects(this.queries.aspectsOf(List.of(rating.id())).get(rating.id())), rating.getFeedback(),
				rating.getSubmittedAt());
	}

	/**
	 * A page of the market's ratings, newest first ({@code listAdminRatings}), for staff with
	 * {@code fulfilment.view-ratings}.
	 */
	@Transactional(readOnly = true)
	public StaffRatingPage list(@Nullable UUID providerId, @Nullable Integer maxOverall,
			@Nullable RatingVisibility visibility, StaffRatingPage.@Nullable Position after, int limit) {
		List<UUID> ids = this.queries.page(providerId, maxOverall, (visibility != null) ? visibility.name() : null,
				(after != null) ? new RatingQueries.Position(after.submittedAt(), after.id()) : null, limit);
		boolean more = ids.size() > limit;
		List<UUID> page = more ? ids.subList(0, limit) : ids;
		Map<UUID, RatingEntity> found = new LinkedHashMap<>();
		this.ratings.findAllById(page).forEach(rating -> found.put(rating.id(), rating));
		Map<UUID, List<RatingQueries.AspectScore>> aspects = this.queries.aspectsOf(page);
		Map<UUID, List<UUID>> rated = this.queries.providersOf(page);
		List<StaffRatingView> items = page.stream()
			.map(found::get)
			.filter(Objects::nonNull)
			.map(rating -> staffView(rating, aspects.get(rating.id()), rated.get(rating.id())))
			.toList();
		StaffRatingView last = items.isEmpty() ? null : items.getLast();
		return new StaffRatingPage(items,
				(more && last != null) ? new StaffRatingPage.Position(last.submittedAt(), last.id()) : null);
	}

	/**
	 * Hides or restores a rating ({@code moderateAdminRating}) for staff with
	 * {@code fulfilment.moderate-ratings} and {@code fulfilment.view-ratings}: it then counts, or no
	 * longer counts, in the providers' summaries from their next publication. Recorded in the
	 * StatusHistory and the AuditLog with the reason code; the note stays on the rating.
	 * @throws RatingNotFoundException if the market has no such rating
	 * @throws OptimisticLockingFailureException if {@code lockVersion} is not the rating's
	 * @throws FulfilmentStateConflictException when hiding a hidden rating or restoring a visible one
	 */
	public StaffRatingView moderate(UUID ratingId, long lockVersion, RatingModeration action,
			RatingModerationReason reason, @Nullable String note, UUID staffUserId) {
		VisitSteps.concurrent(() -> this.transaction.execute(status -> {
			List<UUID> rated = this.queries.providersOf(List.of(ratingId)).getOrDefault(ratingId, List.of());
			// (R), then the rating row.
			this.summaries.lock(rated);
			RatingEntity rating = this.ratings.lockById(ratingId).orElseThrow(RatingNotFoundException::new);
			if (rating.getVersion() != lockVersion) {
				throw new OptimisticLockingFailureException("Rating " + ratingId + " changed");
			}
			try {
				moderateLocked(rating, rated,
						(action == RatingModeration.HIDE) ? RatingLifecycle.Event.HIDE : RatingLifecycle.Event.RESTORE,
						Actor.staff(staffUserId.toString()), staffUserId, reason, note);
			}
			catch (TransitionRejectedException ex) {
				throw new FulfilmentStateConflictException("rating " + rating.getVisibility());
			}
			return Boolean.TRUE;
		}));
		return get(ratingId);
	}

	/**
	 * The moderation of a rating already locked under (R), in the caller's transaction: the table first,
	 * so a refusal throws before any write; then the rating, the summaries' batches, and the
	 * StatusHistory and AuditLog last.
	 * @param rated the rated providers, whose summary locks the caller holds
	 * @throws TransitionRejectedException when the table refuses the event for this actor or state
	 */
	TransitionResult<RatingVisibility, RatingLifecycle.Event> moderateLocked(RatingEntity rating, List<UUID> rated,
			RatingLifecycle.Event event, Actor actor, UUID staffUserId, RatingModerationReason reason,
			@Nullable String note) {
		TransitionResult<RatingVisibility, RatingLifecycle.Event> result = RatingLifecycle.TABLE
			.apply(rating.getVisibility(), event, actor, RatingLifecycle.Context.NONE);
		Instant now = this.steps.now();
		rating.moderate(result.to(), staffUserId, reason, note, now);
		this.ratings.saveAndFlush(rating);
		rated.forEach(providerId -> this.summaries.changed(providerId, now));
		this.history.recordTransition(FulfilmentRecords.RATING, rating.id(), MarketScope.require(), result, SOURCE,
				reason.name(), now);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("occurrenceId", rating.getOccurrenceId().toString());
		details.put("visibility", result.to().name());
		details.put("reason", reason.name());
		this.audit.append(new AuditRecord(actor,
				(event == RatingLifecycle.Event.HIDE) ? "fulfilment.rating-hidden" : "fulfilment.rating-restored",
				FulfilmentRecords.RATING, rating.id().toString(), MarketScope.require(), details));
		return result;
	}

	/** One rating, for staff with {@code fulfilment.view-ratings}. */
	@Transactional(readOnly = true)
	public StaffRatingView get(UUID ratingId) {
		RatingEntity rating = this.ratings.findById(ratingId).orElseThrow(RatingNotFoundException::new);
		return staffView(rating, this.queries.aspectsOf(List.of(ratingId)).get(ratingId),
				this.queries.providersOf(List.of(ratingId)).get(ratingId));
	}

	/**
	 * The signed-in provider's published summary ({@code getMyProviderRatingSummary}): only what was
	 * published at a slot, the count only as a band, and only averages with the minimum count.
	 * @throws AccessNotPermittedException if the account has no provider record
	 */
	@Transactional(readOnly = true)
	public ProviderRatingSummaryView summary(UUID accountId) {
		UUID providerId;
		try {
			providerId = this.providers.recordOf(accountId);
		}
		catch (ProviderNotFoundException ex) {
			throw new AccessNotPermittedException();
		}
		FulfilmentProperties.Market market = this.settings.current();
		int minimum = market.ratingSummaryMinimumCount();
		List<RatingQueries.SummaryRow> rows = this.queries.summaries(providerId);
		LocalDate publishedOn = rows.stream()
			.map(RatingQueries.SummaryRow::publishedOn)
			.max(Comparator.naturalOrder())
			.orElse(null);
		int periodDays = (int) market.ratingSummaryPeriod().toDays();
		RatingQueries.SummaryRow overall = rows.stream()
			.filter(row -> row.aspectCode().equals(RatingQueries.OVERALL))
			.findFirst()
			.orElse(null);
		if (overall == null || overall.count() < minimum) {
			return new ProviderRatingSummaryView(publishedOn, periodDays, minimum, market.ratingSummaryBatchSize(), true,
					null, null, List.of());
		}
		List<ProviderRatingSummaryView.AspectAverage> aspects = rows.stream()
			.filter(row -> !row.aspectCode().equals(RatingQueries.OVERALL) && row.count() >= minimum)
			.map(row -> new ProviderRatingSummaryView.AspectAverage(row.aspectCode(), average(row)))
			.toList();
		return new ProviderRatingSummaryView(publishedOn, periodDays, minimum, market.ratingSummaryBatchSize(), false,
				band(overall.count(), market.ratingCountBands()), average(overall), aspects);
	}

	/** The band {@code count} falls in: the highest lower bound at most it, up to the next one less one. */
	static ProviderRatingSummaryView.CountBand band(int count, List<Integer> bounds) {
		int min = 0;
		Integer max = bounds.isEmpty() ? null : bounds.getFirst() - 1;
		for (int i = 0; i < bounds.size(); i++) {
			if (count >= bounds.get(i)) {
				min = bounds.get(i);
				max = (i + 1 < bounds.size()) ? bounds.get(i + 1) - 1 : null;
			}
		}
		return new ProviderRatingSummaryView.CountBand(min, max);
	}

	private static String average(RatingQueries.SummaryRow row) {
		return BigDecimal.valueOf(row.sum())
			.divide(BigDecimal.valueOf(row.count()), 1, RoundingMode.HALF_UP)
			.toPlainString();
	}

	// ---- Helpers ----

	/**
	 * The occurrence, when the customer rates it ({@link VisitRecipients#rater}: the recipient with an
	 * account, or the payer of a gift to someone without one), read in a transaction of its own before
	 * any other: a refusal of scheduling's read then dooms nothing.
	 */
	private OccurrenceView requireRater(UUID customerId, UUID occurrenceId) {
		return Objects.requireNonNull(this.outside.execute(status -> {
			OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
			AgreementView agreement = this.agreements.get(occurrence.agreementId());
			if (agreement.businessAccountId() != null || (!agreement.recipientCustomerId().equals(customerId)
					&& !agreement.payerCustomerId().equals(customerId))) {
				throw new OccurrenceNotFoundException(occurrenceId);
			}
			if (this.recipients.rater(agreement).filter(customerId::equals).isEmpty()) {
				throw new AccessNotPermittedException();
			}
			return occurrence;
		}));
	}

	/** The scores, checked against the scale and the market's aspects (422), in the market's order. */
	private List<RatingAspect> validScores(int overall, List<RatingAspect> aspects) {
		List<InvalidFulfilmentInputException.InputError> errors = new ArrayList<>();
		if (overall < 1 || overall > 5) {
			errors.add(new InvalidFulfilmentInputException.InputError("/overall", "rating_score_out_of_range"));
		}
		List<String> known = this.settings.current().ratingAspects();
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < aspects.size(); i++) {
			RatingAspect aspect = aspects.get(i);
			if (!known.contains(aspect.code()) || !seen.add(aspect.code())) {
				errors.add(new InvalidFulfilmentInputException.InputError("/aspects/" + i + "/code",
						"rating_aspect_unknown"));
			}
			if (aspect.score() < 1 || aspect.score() > 5) {
				errors.add(new InvalidFulfilmentInputException.InputError("/aspects/" + i + "/score",
						"rating_score_out_of_range"));
			}
		}
		if (!errors.isEmpty()) {
			throw new InvalidFulfilmentInputException(errors);
		}
		return aspects.stream().sorted(Comparator.comparingInt(aspect -> known.indexOf(aspect.code()))).toList();
	}

	/**
	 * The providers a rating of the occurrence counts for: the lead, and the helpers recorded present
	 * (Q17), each with an assignment ACCEPTED or released because the occurrence ended. Read through
	 * assignment's published staffing read, in a transaction of its own, before any lock.
	 */
	private List<UUID> ratedProviders(UUID occurrenceId) {
		return Objects.requireNonNull(this.outside.execute(status -> {
			StaffingView view;
			try {
				view = this.staffing.get(occurrenceId);
			}
			catch (OccurrenceNotFoundException | StaffingNotFoundException ex) {
				// The read marked this transaction for rollback: roll it back quietly.
				status.setRollbackOnly();
				return List.<UUID>of();
			}
			Set<UUID> present = this.visits.findByOccurrenceId(occurrenceId)
				.map(visit -> this.visitQueries.present(visit.id()))
				.orElse(Set.of());
			Set<UUID> rated = new LinkedHashSet<>();
			for (StaffingView.Slot slot : view.slots()) {
				List<StaffingView.Summary> candidates = new ArrayList<>();
				if (slot.current() != null) {
					candidates.add(slot.current());
				}
				candidates.addAll(slot.past());
				for (StaffingView.Summary summary : candidates) {
					boolean worked = summary.status() == AssignmentStatus.ACCEPTED
							|| (summary.status() == AssignmentStatus.RELEASED && summary.endReason() != null
									&& ENDED_WITH_OCCURRENCE.contains(summary.endReason()));
					if (worked && (slot.role() == AssignmentRole.LEAD || present.contains(summary.assignmentId()))) {
						rated.add(summary.providerId());
					}
				}
			}
			return List.copyOf(rated);
		}));
	}

	private static List<RatingAspect> aspects(@Nullable List<RatingQueries.AspectScore> scores) {
		return (scores == null) ? List.of()
				: scores.stream().map(score -> new RatingAspect(score.code(), score.score())).toList();
	}

	private static StaffRatingView staffView(RatingEntity rating, @Nullable List<RatingQueries.AspectScore> scores,
			@Nullable List<UUID> rated) {
		return new StaffRatingView(rating.id(), rating.getOccurrenceId(), rating.getCustomerId(),
				(rated != null) ? rated : List.of(), rating.getOverall(), aspects(scores), rating.getFeedback(),
				rating.getSubmittedAt(), rating.getVisibility(), rating.getModeratedByStaffId(), rating.getModeratedAt(),
				rating.getModerationReason(), rating.getVersion());
	}

}
