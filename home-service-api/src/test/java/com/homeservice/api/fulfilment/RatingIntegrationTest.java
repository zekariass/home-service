package com.homeservice.api.fulfilment;

import static com.homeservice.api.fulfilment.FulfilmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.fulfilment.persistence.RatingQueries;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Ratings and feedback (P1.E1b; fulfilment.yaml RATINGS AND FEEDBACK; Design §6.7, §7.2, §12.1), with
 * the market's ILLUSTRATIVE test values: a 14-day window, aspects punctuality, quality and conduct,
 * a summary minimum and batch of 5, published Mondays at 00:00 in Addis Ababa, bands from 5, 10, 25
 * and 50.
 */
@IntegrationTest
class RatingIntegrationTest {

	/** Wednesday 1 June 2033, 09:00 in Addis Ababa. */
	static final Instant START = Instant.parse("2033-06-01T06:00:00Z");

	static final Duration LENGTH = Duration.ofHours(3);

	static final Instant COMPLETED = START.plus(LENGTH);

	/** Monday 6 June 2033, 00:00 in Addis Ababa: the first slot after the ratings of these tests. */
	static final Instant SLOT = Instant.parse("2033-06-05T21:00:00Z");

	static final UUID STAFF_USER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b11");

	@Autowired
	ApplicationContext context;

	@Autowired
	RatingService ratings;

	@Autowired
	StaffVisitService staffVisits;

	@Autowired
	CustomerVisitService customerVisits;

	@Autowired
	RatingSummaryTimerHandler handler;

	@Autowired
	RatingQueries queries;

	@Autowired
	Timers timers;

	@Autowired
	AuditLog audit;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	FulfilmentTestData data;

	UUID customer;

	UUID lead;

	UUID leadAccount;

	@BeforeEach
	void setUp() {
		this.data = new FulfilmentTestData(this.context);
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		this.customer = UuidV7.next();
		this.leadAccount = UuidV7.next();
		this.lead = this.data.provider(this.leadAccount, "Lead");
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// ---- Rating a visit ----

	@Test
	void theRecipientRatesACompletedVisitOnceWithinTheWindow() {
		UUID occurrence = completedVisit(this.customer);
		at(COMPLETED.plus(Duration.ofDays(1)));
		String key = key();
		CustomerRatingView rated = rate(occurrence, 4, List.of(new RatingAspect("quality", 5),
				new RatingAspect("punctuality", 3)), "Example feedback", key);
		assertThat(rated.overall()).isEqualTo(4);
		// In the market's order of aspects.
		assertThat(rated.aspects()).containsExactly(new RatingAspect("punctuality", 3), new RatingAspect("quality", 5));
		assertThat(rated.feedback()).isEqualTo("Example feedback");
		assertThat(rated.submittedAt()).isEqualTo(COMPLETED.plus(Duration.ofDays(1)));
		assertThat(rated.toString()).doesNotContain("Example feedback");
		assertThat(inMarket(() -> this.ratings.mine(this.customer, occurrence))).isEqualTo(rated);

		// A retry with the same key returns the first rating; another rating is a conflict.
		assertThat(rate(occurrence, 4, List.of(new RatingAspect("quality", 5), new RatingAspect("punctuality", 3)),
				"Example feedback", key))
			.isEqualTo(rated);
		assertThatThrownBy(() -> rate(occurrence, 1, List.of(), null, key()))
			.isInstanceOf(FulfilmentStateConflictException.class);
		assertThat(ratingCount(occurrence)).isEqualTo(1);

		StaffVisitView staff = inMarket(() -> this.staffVisits.get(occurrence));
		assertThat(staff.rating()).isNotNull();
		assertThat(staff.rating().ratingId()).isEqualTo(rated.id());
		assertThat(staff.rating().visibility()).isEqualTo(RatingVisibility.VISIBLE);
	}

	@Test
	void aVisitNotCompletedOrPastTheWindowIsNotRated() {
		UUID confirmed = visit(this.customer);
		at(COMPLETED);
		assertThatThrownBy(() -> rate(confirmed, 5, List.of(), null, key()))
			.isInstanceOf(FulfilmentStateConflictException.class);

		UUID completed = completedVisit(this.customer);
		at(COMPLETED.plus(Duration.ofDays(14)).plusSeconds(1));
		assertThatThrownBy(() -> rate(completed, 5, List.of(), null, key()))
			.isInstanceOf(FulfilmentStateConflictException.class);
		at(COMPLETED.plus(Duration.ofDays(14)));
		assertThat(rate(completed, 5, List.of(), null, key()).overall()).isEqualTo(5);
	}

	@Test
	void onlyTheRecipientRates() {
		UUID payer = UuidV7.next();
		UUID recipient = UuidV7.next();
		UUID gift = completedVisit(payer, recipient);
		UUID own = completedVisit(this.customer);
		at(COMPLETED.plus(Duration.ofHours(1)));
		assertThatThrownBy(() -> inMarket(
				() -> this.ratings.create(payer, gift, 5, List.of(), null, key(), path(gift))))
			.isInstanceOf(AccessNotPermittedException.class);
		assertThatThrownBy(() -> inMarket(
				() -> this.ratings.create(UuidV7.next(), own, 5, List.of(), null, key(), path(own))))
			.isInstanceOf(OccurrenceNotFoundException.class);
		assertThatThrownBy(() -> inMarket(() -> this.ratings.mine(UuidV7.next(), own)))
			.isInstanceOf(RatingNotFoundException.class);
		assertThat(ratingCount(gift) + ratingCount(own)).isZero();
	}

	@Test
	void thePayerRatesAGiftToSomeoneWithoutAnAccount() {
		UUID payer = UuidV7.next();
		Instant now = this.clock.instant();
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		UUID gift = this.data.occurrence(payer, payer, FulfilmentTestData.CONTACT_RECIPIENT, START, LENGTH);
		this.data.team(gift, this.lead);
		this.data.confirm(gift);
		this.data.complete(gift, COMPLETED);
		this.clock.fixAt(now);
		at(COMPLETED.plus(Duration.ofHours(1)));
		// Q19 decided: the person at home has no account, so the payer rates.
		assertThat(inMarket(() -> this.customerVisits.visit(payer, gift)).rating().canRate()).isTrue();
		CustomerRatingView rated = inMarket(
				() -> this.ratings.create(payer, gift, 4, List.of(), null, key(), path(gift)));
		assertThat(rated.overall()).isEqualTo(4);
		assertThat(ratingCount(gift)).isOne();
		assertThat(inMarket(() -> this.customerVisits.visit(payer, gift)).rating().canRate()).isFalse();

		// Only for a recipient without an account: a request naming another account than the
		// agreement's leaves the visit with no rater at all (fail-closed, as for the code).
		UUID otherPayer = UuidV7.next();
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		UUID mismatched = this.data.occurrence(otherPayer, otherPayer,
				"{\"type\": \"CUSTOMER\", \"customerId\": \"" + UuidV7.next() + "\"}", START, LENGTH);
		this.data.team(mismatched, this.lead);
		this.data.confirm(mismatched);
		this.data.complete(mismatched, COMPLETED);
		at(COMPLETED.plus(Duration.ofHours(1)));
		assertThatThrownBy(() -> inMarket(
				() -> this.ratings.create(otherPayer, mismatched, 4, List.of(), null, key(), path(mismatched))))
			.isInstanceOf(AccessNotPermittedException.class);
		assertThat(ratingCount(mismatched)).isZero();
	}

	@Test
	void theAspectsAreTheMarketsEachAtMostOnce() {
		UUID occurrence = completedVisit(this.customer);
		at(COMPLETED.plus(Duration.ofHours(1)));
		assertThatThrownBy(() -> rate(occurrence, 5, List.of(new RatingAspect("cooking", 5)), null, key()))
			.isInstanceOfSatisfying(InvalidFulfilmentInputException.class,
					invalid -> assertThat(invalid.errors()).extracting(InvalidFulfilmentInputException.InputError::code)
						.containsExactly("rating_aspect_unknown"));
		assertThatThrownBy(() -> rate(occurrence, 5,
				List.of(new RatingAspect("quality", 5), new RatingAspect("quality", 4)), null, key()))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		assertThatThrownBy(() -> rate(occurrence, 6, List.of(), null, key()))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		assertThat(ratingCount(occurrence)).isZero();
	}

	@Test
	void aRatingCountsForTheLeadAndTheHelpersRecordedPresent() {
		UUID presentHelper = this.data.provider(UuidV7.next(), "Present");
		UUID absentHelper = this.data.provider(UuidV7.next(), "Absent");
		UUID occurrence = this.data.occurrence(this.customer, this.customer, START, LENGTH);
		FulfilmentTestData.Team team = this.data.team(occurrence, this.lead, presentHelper, absentHelper);
		this.data.confirm(occurrence);
		this.data.present(occurrence, team.helperAssignmentIds().getFirst());
		this.data.complete(occurrence, COMPLETED);
		at(COMPLETED.plus(Duration.ofHours(1)));
		UUID rating = rate(occurrence, 5, List.of(), null, key()).id();
		assertThat(inMarket(() -> this.ratings.get(rating)).providerIds()).containsExactlyInAnyOrder(this.lead,
				presentHelper);
	}

	// ---- Moderation and the staff list ----

	@Test
	void staffHideAndRestoreARating() {
		UUID occurrence = completedVisit(this.customer);
		at(COMPLETED.plus(Duration.ofHours(1)));
		UUID rating = rate(occurrence, 1, List.of(), "Example abuse", key()).id();
		StaffRatingView visible = inMarket(() -> this.ratings.get(rating));
		StaffRatingView hidden = inMarket(() -> this.ratings.moderate(rating, visible.lockVersion(),
				RatingModeration.HIDE, RatingModerationReason.ABUSIVE, "Example note", STAFF_USER));
		assertThat(hidden.visibility()).isEqualTo(RatingVisibility.HIDDEN);
		assertThat(hidden.moderatedByStaffId()).isEqualTo(STAFF_USER);
		assertThat(hidden.moderationReason()).isEqualTo(RatingModerationReason.ABUSIVE);
		assertThat(hidden.feedback()).isEqualTo("Example abuse");
		// Its author still sees it, as given.
		assertThat(inMarket(() -> this.ratings.mine(this.customer, occurrence)).feedback()).isEqualTo("Example abuse");
		assertThatThrownBy(() -> inMarket(() -> this.ratings.moderate(rating, hidden.lockVersion(),
				RatingModeration.HIDE, RatingModerationReason.ABUSIVE, null, STAFF_USER)))
			.isInstanceOf(FulfilmentStateConflictException.class);
		assertThatThrownBy(() -> inMarket(() -> this.ratings.moderate(rating, visible.lockVersion(),
				RatingModeration.RESTORE, RatingModerationReason.RESTORED_AFTER_REVIEW, null, STAFF_USER)))
			.isInstanceOf(OptimisticLockingFailureException.class);
		StaffRatingView restored = inMarket(() -> this.ratings.moderate(rating, hidden.lockVersion(),
				RatingModeration.RESTORE, RatingModerationReason.RESTORED_AFTER_REVIEW, null, STAFF_USER));
		assertThat(restored.visibility()).isEqualTo(RatingVisibility.VISIBLE);
		assertThatThrownBy(() -> inMarket(() -> this.ratings.moderate(UuidV7.next(), 0, RatingModeration.HIDE,
				RatingModerationReason.OTHER, null, STAFF_USER)))
			.isInstanceOf(RatingNotFoundException.class);
		// The AuditLog names the rating and the reason, never the feedback or the note.
		List<String> details = this.data.jdbc()
			.sql("SELECT details::text FROM audit_log WHERE target_id = :id")
			.param("id", rating.toString())
			.query(String.class)
			.list();
		assertThat(details).hasSize(2).noneMatch(text -> text.contains("Example"));
	}

	@Test
	void staffListRatingsNewestFirstByFilterAndPage() {
		UUID other = this.data.provider(UuidV7.next(), "Other");
		UUID low = completedVisit(this.customer);
		UUID high = completedVisit(this.customer);
		UUID otherVisit = this.data.occurrence(this.customer, this.customer, START, LENGTH);
		this.data.team(otherVisit, other);
		this.data.confirm(otherVisit);
		this.data.complete(otherVisit, COMPLETED);
		at(COMPLETED.plus(Duration.ofHours(1)));
		UUID lowRating = rate(low, 2, List.of(), null, key()).id();
		at(COMPLETED.plus(Duration.ofHours(2)));
		UUID highRating = rate(high, 5, List.of(), null, key()).id();
		at(COMPLETED.plus(Duration.ofHours(3)));
		UUID otherRating = rate(otherVisit, 1, List.of(), null, key()).id();

		StaffRatingPage first = inMarket(() -> this.ratings.list(this.lead, null, null, null, 1));
		assertThat(first.items()).extracting(StaffRatingView::id).containsExactly(highRating);
		assertThat(first.next()).isNotNull();
		StaffRatingPage second = inMarket(() -> this.ratings.list(this.lead, null, null, first.next(), 1));
		assertThat(second.items()).extracting(StaffRatingView::id).containsExactly(lowRating);
		assertThat(second.next()).isNull();
		assertThat(inMarket(() -> this.ratings.list(null, 2, null, null, 10)).items()).extracting(StaffRatingView::id)
			.contains(otherRating, lowRating)
			.doesNotContain(highRating);
		assertThat(inMarket(() -> this.ratings.list(other, null, RatingVisibility.HIDDEN, null, 10)).items()).isEmpty();
	}

	// ---- The provider's summary ----

	@Test
	void theSummaryIsPublishedOnlyAtTheSlotAfterABatch() {
		List<UUID> rated = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			rated.add(completedVisit(this.customer));
		}
		at(COMPLETED.plus(Duration.ofDays(1)));
		List<UUID> ratingIds = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			ratingIds.add(rate(rated.get(i), 4 + (i % 2), List.of(new RatingAspect("quality", 5)), null, key()).id());
		}
		// Four net changes: no batch yet, nothing to publish.
		assertThat(publicationTimers()).isEmpty();
		assertThat(summary().belowMinimumCount()).isTrue();
		assertThat(summary().publishedOn()).isNull();

		ratingIds.add(rate(rated.get(4), 3, List.of(new RatingAspect("quality", 4)), null, key()).id());
		// The fifth completes the batch: published at the next slot, never in the rating's transaction.
		assertThat(publicationTimers()).singleElement().satisfies(timer -> {
			assertThat(timer.dueAt()).isEqualTo(SLOT);
			assertThat(timer.payload()).containsEntry(RatingSummaries.SLOT_DATE, "2033-06-06");
		});
		assertThat(summary().belowMinimumCount()).isTrue();

		at(SLOT);
		handle(publicationTimers().getFirst());
		ProviderRatingSummaryView published = summary();
		assertThat(published.publishedOn()).isEqualTo(LocalDate.parse("2033-06-06"));
		assertThat(published.belowMinimumCount()).isFalse();
		assertThat(published.ratingCountBand()).isEqualTo(new ProviderRatingSummaryView.CountBand(5, 9));
		// (4 + 5 + 4 + 5 + 3) / 5 = 4.2; quality (5 + 5 + 5 + 5 + 4) / 5 = 4.8.
		assertThat(published.overallAverage()).isEqualTo("4.2");
		assertThat(published.aspects()).containsExactly(new ProviderRatingSummaryView.AspectAverage("quality", "4.8"));
		assertThat(published.periodDays()).isEqualTo(90);
		assertThat(published.minimumRatingCount()).isEqualTo(5);
		assertThat(published.batchSize()).isEqualTo(5);

		// A hide and a restore cancel out: no batch, no new publication, the summary unchanged.
		StaffRatingView first = inMarket(() -> this.ratings.get(ratingIds.getFirst()));
		StaffRatingView hidden = inMarket(() -> this.ratings.moderate(first.id(), first.lockVersion(),
				RatingModeration.HIDE, RatingModerationReason.OTHER, null, STAFF_USER));
		assertThat(netChanges()).containsEntry(RatingQueries.OVERALL, 1);
		inMarket(() -> this.ratings.moderate(first.id(), hidden.lockVersion(), RatingModeration.RESTORE,
				RatingModerationReason.RESTORED_AFTER_REVIEW, null, STAFF_USER));
		assertThat(netChanges()).isEmpty();
		assertThat(publicationTimers()).hasSize(1);
		assertThat(summary()).isEqualTo(published);
	}

	@Test
	void anAverageBelowTheMinimumIsLeftOut() {
		List<UUID> rated = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			rated.add(completedVisit(this.customer));
		}
		at(COMPLETED.plus(Duration.ofDays(1)));
		for (int i = 0; i < 5; i++) {
			rate(rated.get(i), 5, (i < 3) ? List.of(new RatingAspect("conduct", 5)) : List.of(), null, key());
		}
		at(SLOT);
		handle(publicationTimers().getFirst());
		ProviderRatingSummaryView published = summary();
		assertThat(published.overallAverage()).isEqualTo("5.0");
		assertThat(published.aspects()).isEmpty();
	}

	@Test
	void aSummaryThatFallsBelowTheMinimumShowsNoAverage() {
		List<UUID> rated = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			rated.add(completedVisit(this.customer));
		}
		at(COMPLETED.plus(Duration.ofDays(1)));
		List<CustomerRatingView> ratings = new ArrayList<>();
		for (UUID occurrence : rated) {
			ratings.add(rate(occurrence, 4, List.of(), null, key()));
		}
		at(SLOT);
		handle(publicationTimers().getFirst());
		assertThat(summary().belowMinimumCount()).isFalse();

		// Staff hide five of the six: a complete batch, published at the next slot with one rating left,
		// which is below the minimum, so no average and no band give it away.
		for (CustomerRatingView rating : ratings.subList(0, 5)) {
			StaffRatingView seen = inMarket(() -> this.ratings.get(rating.id()));
			inMarket(() -> this.ratings.moderate(seen.id(), seen.lockVersion(), RatingModeration.HIDE,
					RatingModerationReason.OTHER, null, STAFF_USER));
		}
		Instant nextSlot = SLOT.plus(Duration.ofDays(7));
		Timer next = publicationTimers().stream()
			.filter(timer -> timer.dueAt().equals(nextSlot))
			.findFirst()
			.orElseThrow();
		at(nextSlot);
		handle(next);
		ProviderRatingSummaryView published = summary();
		assertThat(published.publishedOn()).isEqualTo(LocalDate.parse("2033-06-13"));
		assertThat(published.belowMinimumCount()).isTrue();
		assertThat(published.overallAverage()).isNull();
		assertThat(published.ratingCountBand()).isNull();
	}

	@Test
	void anAspectThatFallsBelowTheMinimumIsLeftOutWhileTheOverallAverageStays() {
		List<UUID> rated = new ArrayList<>();
		for (int i = 0; i < 11; i++) {
			rated.add(completedVisit(this.customer));
		}
		at(COMPLETED.plus(Duration.ofDays(1)));
		List<CustomerRatingView> withQuality = new ArrayList<>();
		for (int i = 0; i < 11; i++) {
			CustomerRatingView rating = rate(rated.get(i), 4,
					(i < 6) ? List.of(new RatingAspect("quality", 5)) : List.of(), null, key());
			if (i < 6) {
				withQuality.add(rating);
			}
		}
		at(SLOT);
		handle(publicationTimers().getFirst());
		assertThat(summary().aspects()).containsExactly(new ProviderRatingSummaryView.AspectAverage("quality", "5.0"));

		// Staff hide five of the six with the aspect: both averages have a complete batch, the overall
		// is published with six ratings, the aspect with one, below the minimum.
		for (CustomerRatingView rating : withQuality.subList(0, 5)) {
			StaffRatingView seen = inMarket(() -> this.ratings.get(rating.id()));
			inMarket(() -> this.ratings.moderate(seen.id(), seen.lockVersion(), RatingModeration.HIDE,
					RatingModerationReason.OTHER, null, STAFF_USER));
		}
		Instant nextSlot = SLOT.plus(Duration.ofDays(7));
		Timer next = publicationTimers().stream()
			.filter(timer -> timer.dueAt().equals(nextSlot))
			.findFirst()
			.orElseThrow();
		at(nextSlot);
		handle(next);
		ProviderRatingSummaryView published = summary();
		assertThat(published.publishedOn()).isEqualTo(LocalDate.parse("2033-06-13"));
		assertThat(published.belowMinimumCount()).isFalse();
		assertThat(published.overallAverage()).isEqualTo("4.0");
		assertThat(published.aspects()).isEmpty();
	}

	@Test
	void aSlotScheduledUnderAnEarlierSettingKeepsItsStoredDueTime() {
		List<UUID> rated = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			rated.add(completedVisit(this.customer));
		}
		at(COMPLETED.plus(Duration.ofDays(1)));
		for (UUID occurrence : rated.subList(0, 5)) {
			rate(occurrence, 4, List.of(), null, key());
		}
		// As if the publication time or the market's time zone changed after this slot was scheduled.
		Instant stored = SLOT.plus(Duration.ofHours(1));
		setTimer(publicationTimers().getFirst(), stored, "SCHEDULED");

		// A sixth rating still completes a batch for the same slot date: it neither fails nor moves it.
		assertThat(rate(rated.get(5), 5, List.of(), null, key()).overall()).isEqualTo(5);
		assertThat(publicationTimers()).singleElement().satisfies(timer -> {
			assertThat(timer.dueAt()).isEqualTo(stored);
			assertThat(timer.payload()).containsEntry(RatingSummaries.SLOT_DATE, "2033-06-06");
		});
	}

	@Test
	void aBatchAfterItsSlotDatesPublicationWaitsForTheFollowingSlot() {
		List<UUID> rated = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			rated.add(completedVisit(this.customer));
		}
		at(COMPLETED.plus(Duration.ofDays(1)));
		for (UUID occurrence : rated.subList(0, 5)) {
			rate(occurrence, 4, List.of(), null, key());
		}
		// The slot of 6 June was published an hour early under an earlier publication time, which has
		// since moved later on the same date: the next slot falls on a date whose publication has run.
		setTimer(publicationTimers().getFirst(), SLOT.minus(Duration.ofHours(1)), "FIRED");
		at(SLOT.minus(Duration.ofMinutes(30)));

		rate(rated.get(5), 5, List.of(), null, key());
		Instant following = SLOT.plus(Duration.ofDays(7));
		assertThat(publicationTimers()).filteredOn(timer -> timer.status() == TimerStatus.SCHEDULED)
			.singleElement()
			.satisfies(timer -> {
				assertThat(timer.dueAt()).isEqualTo(following);
				assertThat(timer.payload()).containsEntry(RatingSummaries.SLOT_DATE, "2033-06-13");
			});
	}

	@Test
	void thePublicationNeverWaitsOnARatingChangeThatHoldsTheProvidersLock() throws Exception {
		List<UUID> rated = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			rated.add(completedVisit(this.customer));
		}
		at(COMPLETED.plus(Duration.ofDays(1)));
		for (UUID occurrence : rated) {
			rate(occurrence, 4, List.of(), null, key());
		}
		Timer timer = publicationTimers().getFirst();
		at(SLOT);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			// A request holding (R), as a rating change does while it counts its batches.
			Future<?> request = executor.submit(() -> MarketScope.run(ETHIOPIA,
					() -> this.transactions.executeWithoutResult(tx -> {
						this.queries.lockSummary(this.lead);
						locked.countDown();
						await(release);
					})));
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
			long started = System.nanoTime();
			assertThatThrownBy(() -> handle(timer)).isInstanceOf(RatingSummaries.RatingSummaryBusyException.class);
			assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
			assertThat(summary().publishedOn()).isNull();
			release.countDown();
			request.get(30, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
		// The retry publishes.
		handle(timer);
		assertThat(summary().overallAverage()).isEqualTo("4.0");
	}

	@Test
	void theCountBandNeverGivesTheNumber() {
		List<Integer> bounds = List.of(5, 10, 25, 50);
		assertThat(RatingService.band(5, bounds)).isEqualTo(new ProviderRatingSummaryView.CountBand(5, 9));
		assertThat(RatingService.band(9, bounds)).isEqualTo(new ProviderRatingSummaryView.CountBand(5, 9));
		assertThat(RatingService.band(10, bounds)).isEqualTo(new ProviderRatingSummaryView.CountBand(10, 24));
		assertThat(RatingService.band(77, bounds)).isEqualTo(new ProviderRatingSummaryView.CountBand(50, null));
	}

	// ---- Helpers ----

	private UUID visit(UUID customer) {
		Instant now = this.clock.instant();
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		UUID occurrence = this.data.occurrence(customer, customer, START, LENGTH);
		this.data.team(occurrence, this.lead);
		this.data.confirm(occurrence);
		this.clock.fixAt(now);
		return occurrence;
	}

	private UUID completedVisit(UUID customer) {
		UUID occurrence = visit(customer);
		this.data.complete(occurrence, COMPLETED);
		return occurrence;
	}

	private UUID completedVisit(UUID payer, UUID recipient) {
		Instant now = this.clock.instant();
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		UUID occurrence = this.data.occurrence(payer, recipient, START, LENGTH);
		this.data.team(occurrence, this.lead);
		this.data.confirm(occurrence);
		this.data.complete(occurrence, COMPLETED);
		this.clock.fixAt(now);
		return occurrence;
	}

	private CustomerRatingView rate(UUID occurrence, int overall, List<RatingAspect> aspects, String feedback,
			String key) {
		return inMarket(
				() -> this.ratings.create(this.customer, occurrence, overall, aspects, feedback, key, path(occurrence)));
	}

	private ProviderRatingSummaryView summary() {
		return inMarket(() -> this.ratings.summary(this.leadAccount));
	}

	private java.util.Map<String, Integer> netChanges() {
		return inMarket(() -> this.transactions
			.execute(tx -> this.queries.netChanges(this.lead, this.clock.instant().minus(Duration.ofDays(90)))));
	}

	private List<Timer> publicationTimers() {
		return inMarket(
				() -> this.timers.findByTarget(TimerTarget.of(FulfilmentRecords.RATING_SUMMARY, this.lead)));
	}

	private void setTimer(Timer timer, Instant dueAt, String status) {
		this.data.jdbc()
			.sql("""
					UPDATE shared_timer SET due_at = :dueAt, next_attempt_at = :dueAt, status = :status,
					       fired_at = CASE WHEN :status = 'FIRED' THEN CAST(:dueAt AS timestamptz) END
					WHERE id = :id""")
			.param("dueAt", java.sql.Timestamp.from(dueAt))
			.param("status", status)
			.param("id", timer.id())
			.update();
	}

	private void handle(Timer timer) {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(tx -> this.handler.handle(timer)));
	}

	private long ratingCount(UUID occurrence) {
		return this.data.jdbc()
			.sql("SELECT count(*) FROM fulfilment_ratings WHERE occurrence_id = :id")
			.param("id", occurrence)
			.query(Long.class)
			.single();
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(30, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private void at(Instant instant) {
		this.clock.fixAt(instant);
	}

	private <T> T inMarket(Supplier<T> action) {
		return MarketScope.call(ETHIOPIA, action::get);
	}

	private static String key() {
		return UUID.randomUUID().toString();
	}

	private static String path(UUID occurrence) {
		return "/api/v1/visits/" + occurrence + "/rating";
	}

}
