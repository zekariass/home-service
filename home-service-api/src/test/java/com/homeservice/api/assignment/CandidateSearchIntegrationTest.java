package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.BOLE;
import static com.homeservice.api.assignment.AssignmentTestData.BOLE_PIN;
import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static com.homeservice.api.assignment.AssignmentTestData.KIRKOS;
import static com.homeservice.api.assignment.AssignmentTestData.cleaner;
import static com.homeservice.api.assignment.AssignmentTestData.offset;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.assignment.CandidateSearchView.Candidate;
import com.homeservice.api.assignment.CandidateSearchView.NotAssignable;
import com.homeservice.api.provider.EligibilityReason;
import com.homeservice.api.provider.EligibilityReasonCode;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.PricedTestItem;
import com.homeservice.api.shared.persistence.PricedTestItemRepository;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * The candidate search through its service (assignment.yaml CANDIDATE SEARCH, BLOCKERS, FLAGS,
 * RANKING): who is a ranked candidate, with which flags, who is not assignable and why, the
 * filters, the rounding of distances, the rate limit and the audit entries. Providers are fake and
 * live around a made-up point in Bole; the search is for Tuesday 10:00 to 12:00 in Addis Ababa.
 */
@IntegrationTest
class CandidateSearchIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final Instant ENDS = STARTS.plus(Duration.ofHours(2));

	@Autowired
	ApplicationContext context;

	@Autowired
	CandidateSearch search;

	@Autowired
	CandidateTargets targets;

	@Autowired
	ProviderHolds holds;

	@Autowired
	TestClock clock;

	@Autowired
	PricedTestItemRepository items;

	@Autowired
	CurrencyDefinitions currencies;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	AuditLog audit;

	TransactionTemplate transactions;

	AssignmentTestData data;

	final UUID staffUser = UuidV7.next();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new AssignmentTestData(this.context);
		this.transactions = new TransactionTemplate(this.transactionManager);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void aSlotAssessmentIsRefusedInsideATransaction() {
		// The assessment takes a search turn and runs in its own transaction, before the assignment
		// step's: inside a caller's transaction it would hold that transaction's connection while it
		// waits for a turn and searches (review S1).
		CandidateQuery.OccurrenceTarget target = new CandidateQuery.OccurrenceTarget(UuidV7.next(), null);
		TransactionTemplate outer = new TransactionTemplate(this.transactionManager);

		assertThatThrownBy(() -> MarketScope.run(ETHIOPIA, () -> outer.executeWithoutResult(
				status -> this.search.assessForSlot(target, UuidV7.next(), UuidV7.next(), null))))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("A slot assessment runs before the assignment step's transaction");
	}

	@Test
	void candidatesAreRankedWithTheirFlagsAndTheOthersListedWithTheirBlockers() {
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		UUID outside = this.data.provider(cleaner("Outside", offset(BOLE_PIN, 0, 6000)).coverage(KIRKOS), NOW);
		UUID english = this.data.provider(cleaner("English", offset(BOLE_PIN, 500, 0)).languages("en"), NOW);
		UUID unavailable = this.data.provider(cleaner("Unavailable", offset(BOLE_PIN, -500, 0)).unavailable(), NOW);
		UUID ineligible = this.data.provider(cleaner("Ineligible", offset(BOLE_PIN, 0, 500)).missingCheck(), NOW);
		UUID busy = this.data.provider(cleaner("Busy", offset(BOLE_PIN, 0, -500)), NOW);
		UUID onLeave = this.data.provider(cleaner("Leave", offset(BOLE_PIN, 300, 300)), NOW);
		UUID overworked = this.data.provider(cleaner("Overworked", offset(BOLE_PIN, -300, -300)), NOW);
		UUID farAway = this.data.provider(cleaner("Far", offset(BOLE_PIN, 25_000, 0)), NOW);
		Set<UUID> mine = Set.of(near, outside, english, unavailable, ineligible, busy, onLeave, overworked, farAway);

		// Busy: another hold overlaps. Overworked: 9 hours later that day, so 11 with this one.
		ProviderHoldView conflicting = hold(busy, STARTS.plus(Duration.ofHours(1)), ENDS.plus(Duration.ofHours(1)));
		hold(overworked, Instant.parse("2033-05-03T10:00:00Z"), Instant.parse("2033-05-03T19:00:00Z"));
		approvedLeave(onLeave, LocalDate.of(2033, 5, 3));
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", UuidV7.next());

		CandidateSearchView result = search(query(requestId).languages("am").build(), false);

		Map<UUID, Candidate> candidates = result.candidates()
			.stream()
			.filter(candidate -> mine.contains(candidate.providerId()))
			.collect(Collectors.toMap(Candidate::providerId, Function.identity()));
		Map<UUID, NotAssignable> notAssignable = result.notAssignable()
			.stream()
			.filter(provider -> mine.contains(provider.providerId()))
			.collect(Collectors.toMap(NotAssignable::providerId, Function.identity()));

		assertThat(candidates).containsOnlyKeys(near, outside, english, unavailable);
		assertThat(notAssignable).containsOnlyKeys(ineligible, busy, onLeave, overworked);

		assertThat(candidates.get(near).flags()).isEmpty();
		assertThat(candidates.get(near).recommended()).isTrue();
		assertThat(candidates.get(near).inCoverage()).isTrue();
		assertThat(candidates.get(near).languageMatch()).isEqualTo(CandidateLanguageMatch.MATCH);
		assertThat(candidates.get(outside).flags()).containsExactly(CandidateFlagCode.OUTSIDE_COVERAGE);
		assertThat(candidates.get(english).flags()).containsExactly(CandidateFlagCode.LANGUAGE_MISMATCH);
		assertThat(candidates.get(unavailable).flags()).containsExactly(CandidateFlagCode.OUTSIDE_AVAILABILITY);
		assertThat(candidates.get(unavailable).availability().withinCalendar()).isFalse();
		assertThat(List.of(outside, english, unavailable))
			.allSatisfy(id -> assertThat(candidates.get(id).recommended()).as("flagged").isFalse());
		assertThat(candidates.get(outside).approximateDistanceMeters())
			.isGreaterThan(candidates.get(near).approximateDistanceMeters());

		assertThat(notAssignable.get(ineligible).blockers()).singleElement().satisfies(blocker -> {
			assertThat(blocker.code()).isEqualTo(CandidateBlockerCode.PROVIDER_NOT_ELIGIBLE);
			assertThat(blocker.eligibilityReasons()).singleElement().satisfies(reason -> {
				assertThat(reason.code()).isEqualTo(EligibilityReasonCode.CHECK_NOT_SATISFIED);
				assertThat(reason.stage()).isEqualTo(PipelineStage.TRAINING);
			});
		});
		assertThat(notAssignable.get(busy).blockers()).singleElement().satisfies(blocker -> {
			assertThat(blocker.code()).isEqualTo(CandidateBlockerCode.TIME_CONFLICT);
			assertThat(blocker.conflict()).isNotNull();
			assertThat(blocker.conflict().kind()).isEqualTo(TimeBlockKind.HOLD);
			assertThat(blocker.conflict().startsAt()).isEqualTo(conflicting.startsAt());
			assertThat(blocker.conflict().blockedUntil()).isEqualTo(conflicting.blockedUntil());
		});
		assertThat(notAssignable.get(onLeave).blockers()).extracting(CandidateSearchView.Blocker::code)
			.containsExactly(CandidateBlockerCode.ON_LEAVE);
		assertThat(notAssignable.get(overworked).blockers()).extracting(CandidateSearchView.Blocker::code)
			.containsExactly(CandidateBlockerCode.WORK_LIMIT);

		assertThat(result.radiusMeters()).isEqualTo(10_000);
		assertThat(result.rankingConfigVersion()).isEqualTo("assignment.ranking/default/1");
		assertThat(result.withheld()).containsExactly(AssignmentWithheldSection.VETTING_DETAILS);
		assertThat(result.target().requestId()).isEqualTo(requestId);
		assertThat(result.target().timeZone().getId()).isEqualTo("Africa/Addis_Ababa");
		assertThat(result.candidates()).extracting(Candidate::rank)
			.containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, result.candidates().size())
				.boxed()
				.toList());
		assertThat(result.candidates()).allSatisfy(candidate -> {
			assertThat(candidate.approximateDistanceMeters() % 500).as("rounded to the step").isZero();
			assertThat(candidate.approximateDistanceMeters()).isLessThanOrEqualTo(10_000);
		});
		assertThat(result.notAssignable())
			.allSatisfy(provider -> assertThat(provider.approximateDistanceMeters() % 500).isZero());
	}

	@Test
	void theScoreIsTheWeightedSumOfItsRoundedComponents() {
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		hold(near, Instant.parse("2033-05-02T10:00:00Z"), Instant.parse("2033-05-02T13:00:00Z"));
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", UuidV7.next());

		Candidate candidate = mine(search(query(requestId).build(), true), near);

		Map<RankingFactor, CandidateSearchView.ScoreComponent> components = candidate.scoreComponents()
			.stream()
			.collect(Collectors.toMap(CandidateSearchView.ScoreComponent::factor, Function.identity()));
		assertThat(components).containsOnlyKeys(RankingFactor.values());
		BigDecimal distance = BigDecimal.ONE.subtract(BigDecimal.valueOf(candidate.approximateDistanceMeters())
			.divide(BigDecimal.valueOf(10_000), 2, java.math.RoundingMode.HALF_UP));
		assertThat(components.get(RankingFactor.DISTANCE).value()).isEqualByComparingTo(distance);
		// 180 of 2,880 minutes held this week.
		assertThat(components.get(RankingFactor.WORKLOAD).value()).isEqualByComparingTo("0.94");
		assertThat(candidate.workload().assignedMinutesInWeek()).isEqualTo(180);
		assertThat(candidate.workload().assignedMinutesOnDay()).as("Tuesday").isZero();
		assertThat(components.get(RankingFactor.CERTIFICATION).value()).as("level-2 of 3").isEqualByComparingTo("0.50");
		assertThat(components.get(RankingFactor.RATING).value()).as("neutral").isEqualByComparingTo("0.50");
		assertThat(components.get(RankingFactor.LANGUAGE).value()).as("none requested").isEqualByComparingTo("0.50");
		assertThat(components.get(RankingFactor.CONTINUITY).value()).isEqualByComparingTo("0");
		BigDecimal sum = candidate.scoreComponents()
			.stream()
			.map(component -> component.value().multiply(component.weight()))
			.reduce(BigDecimal.ZERO, BigDecimal::add)
			.setScale(2, java.math.RoundingMode.HALF_UP);
		assertThat(candidate.score()).isEqualByComparingTo(sum);
		assertThat(candidate.languageMatch()).isEqualTo(CandidateLanguageMatch.NOT_REQUESTED);
		assertThat(candidate.eligibleUntil()).isNull();
	}

	@Test
	void theFiltersAndTheSortAreApplied() {
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		UUID outside = this.data.provider(cleaner("Outside", offset(BOLE_PIN, 0, 4500)).coverage(KIRKOS), NOW);
		UUID expert = this.data.provider(cleaner("Expert", offset(BOLE_PIN, 0, 9500)).level("level-3"), NOW);
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);

		assertThat(ids(search(query(requestId).radius(15_000).minimumLevel("level-3").build(), true))).contains(expert)
			.doesNotContain(near, outside);
		assertThat(ids(search(query(requestId).radius(15_000).onlyUnflagged().build(), true))).contains(near)
			.doesNotContain(outside);
		// Search points are 1 to 2 km from the homes, so these distances cannot tie.
		List<UUID> byDistance = ids(search(query(requestId).radius(15_000).sort(CandidateSort.DISTANCE).build(), true))
			.stream()
			.filter(Set.of(near, expert, outside)::contains)
			.toList();
		assertThat(byDistance).containsExactly(near, outside, expert);
		assertThat(search(query(requestId).excludeNotAssignable().build(), true).notAssignable()).isEmpty();
		assertThat(search(query(requestId).build(), true).withheld()).isEmpty();
	}

	@Test
	void aWiderRadiusFindsMoreAndFlagsThemBeyondTheDefault() {
		UUID far = this.data.provider(cleaner("Far", offset(BOLE_PIN, 0, 16_000)), NOW);
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);

		assertThat(ids(search(query(requestId).build(), true))).doesNotContain(far);
		CandidateSearchView wide = search(query(requestId).radius(20_001).build(), true);

		assertThat(wide.radiusMeters()).as("rounded up to the step").isEqualTo(20_500);
		assertThat(mine(wide, far).flags()).contains(CandidateFlagCode.BEYOND_RADIUS);
	}

	@Test
	void aVisitOfAnEnhancedServiceHasNoAssignableProviderUntilMeetAndGreetsAreRecorded() {
		String care = this.data.enhancedService(NOW);
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		this.data.passEnhancedChecks(List.of(near), NOW);
		UUID requestId = this.data.requestTarget(care, BOLE_PIN, BOLE, "enhanced-safeguarding", UuidV7.next());

		assertMeetAndGreetBlocks(search(query(requestId).build(), true), near);
	}

	@Test
	void aRecordedStandardTierDoesNotLiftTheMeetAndGreetOfAServiceTheCatalogueHasEnhanced() {
		String care = this.data.enhancedService(NOW);
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		this.data.passEnhancedChecks(List.of(near), NOW);
		UUID requestId = this.data.requestTarget(care, BOLE_PIN, BOLE, "standard", UuidV7.next());

		assertMeetAndGreetBlocks(search(query(requestId).build(), true), near);
	}

	@Test
	void aRecordedEnhancedTierKeepsTheMeetAndGreetForAServiceTheCatalogueHasStandard() {
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		UUID enhanced = this.data.requestTarget(BOLE_PIN, BOLE, "enhanced-safeguarding", UuidV7.next());
		UUID standard = this.data.requestTarget(BOLE_PIN, BOLE, "standard", UuidV7.next());

		assertMeetAndGreetBlocks(search(query(enhanced).build(), true), near);
		assertThat(ids(search(query(standard).build(), true))).as("both tiers standard: no meet-and-greet")
			.contains(near);
	}

	@Test
	void distancesAreRoundedUpToTheStep() {
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);
		search(query(requestId).build(), false);
		// About 1,230 m from the pin, and still within the annulus around the home (at the pin).
		this.data.pointAt(near, offset(BOLE_PIN, 1_234, 0));

		assertThat(mine(search(query(requestId).build(), false), near).approximateDistanceMeters())
			.as("rounded up to a multiple of 500, not down or to the nearest")
			.isEqualTo(1_500);
	}

	@Test
	void vettingStagesAreWithheldWithoutThePermission() {
		String care = this.data.enhancedService(NOW);
		UUID unvetted = this.data.provider(cleaner("Unvetted", BOLE_PIN), NOW);
		UUID requestId = this.data.requestTarget(care, BOLE_PIN, BOLE, "enhanced-safeguarding", UuidV7.next());

		CandidateSearchView without = search(query(requestId).build(), false);
		CandidateSearchView with = search(query(requestId).build(), true);

		assertThat(without.withheld()).containsExactly(AssignmentWithheldSection.VETTING_DETAILS);
		assertThat(eligibilityStages(without, unvetted)).as("vetting stages withheld").containsOnlyNulls().hasSize(2);
		assertThat(with.withheld()).isEmpty();
		assertThat(eligibilityStages(with, unvetted)).containsExactlyInAnyOrder(PipelineStage.POLICE_CLEARANCE,
				PipelineStage.HEALTH_CHECK);
	}

	@Test
	void aSuspendedProviderIsInNeitherList() {
		UUID suspended = this.data.provider(cleaner("Suspended", BOLE_PIN), NOW);
		UUID active = this.data.provider(cleaner("Active", offset(BOLE_PIN, 200, 0)), NOW);
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);
		this.data.status(suspended, "SUSPENDED");

		CandidateSearchView result = search(query(requestId).build(), true);

		assertThat(ids(result)).contains(active).doesNotContain(suspended);
		assertThat(result.notAssignable()).extracting(NotAssignable::providerId).doesNotContain(suspended);
	}

	@Test
	void theDailyLimitCountsLocalDaysInTheMarketsZoneAcrossMidnight() {
		// Tuesday 23:00 to Wednesday 01:00 in Addis Ababa (UTC+3), all on Tuesday in UTC.
		Instant lateStart = Instant.parse("2033-05-03T20:00:00Z");
		Instant lateEnd = Instant.parse("2033-05-03T22:00:00Z");
		// 9.5 hours on Wednesday 02:00 to 11:30 local: with this visit's hour after midnight, 630 minutes.
		UUID overWednesday = this.data.provider(cleaner("Wednesday", BOLE_PIN), NOW);
		hold(overWednesday, Instant.parse("2033-05-03T23:00:00Z"), Instant.parse("2033-05-04T08:30:00Z"));
		// 9 hours on Tuesday 14:00 to 23:00 local: over 600 only if the visit were all counted on Tuesday.
		UUID fullTuesday = this.data.provider(cleaner("Tuesday", offset(BOLE_PIN, 200, 0)), NOW);
		hold(fullTuesday, Instant.parse("2033-05-03T11:00:00Z"), Instant.parse("2033-05-03T20:00:00Z"));
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);

		CandidateSearchView midnight = search(query(requestId).at(lateStart, lateEnd).build(), true);
		CandidateSearchView halfPast = search(query(requestId)
			.at(lateStart.plus(Duration.ofMinutes(30)), lateEnd.plus(Duration.ofMinutes(30)))
			.build(), true);

		assertThat(blockers(midnight, overWednesday)).containsExactly(CandidateBlockerCode.WORK_LIMIT);
		assertThat(ids(halfPast)).as("570 minutes on Tuesday and 90 on Wednesday, local").contains(fullTuesday);
	}

	@Test
	void theWeeklyLimitCountsTheIsoWeekInTheMarketsZone() {
		UUID fullWeek = this.data.provider(cleaner("Week", BOLE_PIN), NOW);
		UUID rested = this.data.provider(cleaner("Rested", offset(BOLE_PIN, 200, 0)), NOW);
		// 9 h 36 min on each of Tuesday to Saturday, 08:00 local: 2,880 minutes, the weekly limit.
		for (int day = 3; day <= 7; day++) {
			Instant start = Instant.parse("2033-05-0" + day + "T05:00:00Z");
			hold(fullWeek, start, start.plus(Duration.ofMinutes(576)));
		}
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);
		// Sunday 10:00 to 11:00 local, the same ISO week: 60 minutes that day, 2,940 in the week.
		CandidateSearchView sunday = search(query(requestId)
			.at(Instant.parse("2033-05-08T07:00:00Z"), Instant.parse("2033-05-08T08:00:00Z"))
			.build(), true);
		// The next Monday is another week.
		CandidateSearchView monday = search(query(requestId)
			.at(Instant.parse("2033-05-09T07:00:00Z"), Instant.parse("2033-05-09T08:00:00Z"))
			.build(), true);

		assertThat(blockers(sunday, fullWeek)).containsExactly(CandidateBlockerCode.WORK_LIMIT);
		assertThat(ids(sunday)).contains(rested);
		assertThat(ids(monday)).contains(fullWeek);
	}

	@Test
	void aSearchInsideTheCallersTransactionLeavesItsPersistenceContextAlone() {
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);
		this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		CurrencyDefinition birr = this.currencies.require("ETB");
		UUID itemId = MarketScope.call(ETHIOPIA, () -> this.items
			.save(new PricedTestItem("TS-C1A0-0001", "Caller's item", Money.of("100.00", "ETB"), birr))
			.getId());
		try {
			MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> {
				PricedTestItem item = this.items.findById(itemId).orElseThrow();
				this.search.search(query(requestId).build(), new CandidateSearch.Caller(this.staffUser, false));
				item.reprice(Money.of("250.00", "ETB"), birr);
			}));

			assertThat(MarketScope.call(ETHIOPIA, () -> this.items.findById(itemId).orElseThrow().getPrice()))
				.as("the caller's entity is still managed after the search, so its change is saved")
				.isEqualTo(Money.of("250.00", "ETB"));
		}
		finally {
			MarketScope.run(ETHIOPIA, () -> this.items.deleteById(itemId));
		}
	}

	/**
	 * A caller whose transaction has appended to the market's AuditLog holds that chain until it
	 * commits. The checks of a vetting-details viewer append to it on other connections; their lock
	 * wait is bounded, so the search fails instead of waiting for a commit that waits for it.
	 */
	@Test
	void aSearchInsideATransactionHoldingTheMarketsAuditChainFailsInsteadOfWaitingForever() {
		String care = this.data.enhancedService(NOW);
		this.data.provider(cleaner("Unvetted", BOLE_PIN), NOW);
		UUID requestId = this.data.requestTarget(care, BOLE_PIN, BOLE, "enhanced-safeguarding", UuidV7.next());
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<?> caller = pool.submit(() -> MarketScope.run(ETHIOPIA,
					() -> this.transactions.executeWithoutResult(status -> {
						this.audit.append(new AuditRecord(Actor.system("assignment-test"), "assignment.test-entry",
								"assignment.test-target", UuidV7.next().toString(), ETHIOPIA, Map.of()));
						this.search.search(query(requestId).build(), new CandidateSearch.Caller(this.staffUser, true));
					})));

			assertThatThrownBy(() -> caller.get(25, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.hasCauseInstanceOf(CannotAcquireLockException.class);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void everySearchIsAuditedAndCountedOnTheRequestTarget() {
		UUID near = this.data.provider(cleaner("Near", BOLE_PIN), NOW);
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);

		search(query(requestId).build(), false);

		Map<String, Object> entry = this.data.jdbc.sql("""
				select actor_type, actor_id, target_type, details::text as details from audit_log
				where action = :action and target_id = :target""")
			.param("action", CandidateSearch.SEARCH_ACTION)
			.param("target", requestId.toString())
			.query()
			.singleRow();
		assertThat(entry.get("actor_type")).isEqualTo("STAFF");
		assertThat(entry.get("actor_id")).isEqualTo(this.staffUser.toString());
		assertThat(entry.get("target_type")).isEqualTo(CandidateSearch.REQUEST_TARGET_TYPE);
		assertThat((String) entry.get("details")).contains(near.toString()).contains("\"radiusMeters\":10000")
			.doesNotContain("atitude").doesNotContain("Near");
		assertThat(this.data.jdbc.sql("select search_count from candidate_request_targets where request_id = :id")
			.param("id", requestId)
			.query(Integer.class)
			.single()).isEqualTo(1);
	}

	@Test
	void movingThePinOfASearchedRequestIsAudited() {
		UUID customer = UuidV7.next();
		UUID searched = this.data.requestTarget(BOLE_PIN, BOLE, "standard", customer);
		search(query(searched).build(), true);
		UUID unsearched = this.data.requestTarget(BOLE_PIN, BOLE, "standard", customer);

		for (UUID requestId : List.of(searched, unsearched)) {
			MarketScope.run(ETHIOPIA, () -> this.targets.record(new NewCandidateTarget(requestId,
					AssignmentTestData.SERVICE, "regular", "standard", offset(BOLE_PIN, 200, 0), BOLE, List.of(),
					customer), AssignmentTestData.STAFF));
		}

		List<String> audited = this.data.jdbc.sql("""
				select details::text from audit_log where action = :action and details::text like :request""")
			.param("action", CandidateTargets.PIN_MOVED_ACTION)
			.param("request", "%" + searched + "%")
			.query(String.class)
			.list();
		assertThat(audited).singleElement()
			.satisfies(details -> assertThat(details).contains("\"searchesSoFar\":1").doesNotContain("atitude"));
		assertThat(this.data.jdbc.sql("select count(*) from audit_log where action = :action and details::text like :request")
			.param("action", CandidateTargets.PIN_MOVED_ACTION)
			.param("request", "%" + unsearched + "%")
			.query(Integer.class)
			.single()).isZero();
	}

	@Test
	void aSearchTheRecordsCannotAnswerIsRefusedWithItsReason() {
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);
		UUID withoutPin = this.data.requestTarget(null, null, "standard", null);

		assertInvalid(query(UuidV7.next()).build(), "/target/requestId", "request_target_unknown");
		assertInvalid(query(withoutPin).build(), "/target/requestId", "service_location_unknown");
		assertInvalid(query(requestId).radius(30_001).build(), "/radiusMeters", "out_of_range");
		assertInvalid(query(requestId).minimumLevel("level-9").build(), "/minimumCertificationLevel",
				"unknown_certification_level");
		assertInvalid(new CandidateQuery(new CandidateQuery.RequestTarget(requestId, ENDS, STARTS, null), null,
				List.of(), null, false, true, CandidateSort.SCORE, 20), "/target/endsAt", "not_after_start");
		assertInvalid(new CandidateQuery(new CandidateQuery.RequestTarget(requestId, STARTS, ENDS, "electrician"), null,
				List.of(), null, false, true, CandidateSort.SCORE, 20), "/target/skillCode", "unknown_skill");
		assertThatThrownBy(() -> search(new CandidateQuery(new CandidateQuery.OccurrenceTarget(UuidV7.next(), null),
				null, List.of(), null, false, true, CandidateSort.SCORE, 20), true))
			.isInstanceOf(OccurrenceNotFoundException.class);
	}

	@Test
	void searchesAboveTheHourlyLimitAreRefusedUntilTheOldestIsAnHourOld() {
		UUID requestId = this.data.requestTarget(BOLE_PIN, BOLE, "standard", null);
		Timestamp oldest = Timestamp.from(NOW.minus(Duration.ofMinutes(50)));
		for (int i = 0; i < 60; i++) {
			this.data.jdbc.sql("""
					insert into candidate_searches (id, market_id, staff_user_id, searched_at)
					values (:id, :market, :staff, :at)""")
				.param("id", UuidV7.next())
				.param("market", ETHIOPIA)
				.param("staff", this.staffUser)
				.param("at", (i == 0) ? oldest : Timestamp.from(NOW.minusSeconds(60)))
				.update();
		}

		assertThatThrownBy(() -> search(query(requestId).build(), true))
			.isInstanceOfSatisfying(CandidateSearchRateLimitedException.class,
					ex -> assertThat(ex.retryAfter()).isEqualTo(Duration.ofMinutes(10)));

		this.clock.fixAt(NOW.plus(Duration.ofMinutes(10)));
		assertThat(search(query(requestId).build(), true).radiusMeters()).isEqualTo(10_000);
	}

	private static void assertMeetAndGreetBlocks(CandidateSearchView result, UUID providerId) {
		assertThat(ids(result)).doesNotContain(providerId);
		assertThat(result.notAssignable()).filteredOn(provider -> provider.providerId().equals(providerId))
			.singleElement()
			.satisfies(provider -> assertThat(provider.blockers()).extracting(CandidateSearchView.Blocker::code)
				.contains(CandidateBlockerCode.MEET_AND_GREET_NOT_RECORDED));
	}

	private static List<CandidateBlockerCode> blockers(CandidateSearchView result, UUID providerId) {
		return result.notAssignable()
			.stream()
			.filter(provider -> provider.providerId().equals(providerId))
			.findFirst()
			.orElseThrow(() -> new AssertionError("not in notAssignable: " + providerId))
			.blockers()
			.stream()
			.map(CandidateSearchView.Blocker::code)
			.toList();
	}

	private static List<PipelineStage> eligibilityStages(CandidateSearchView result, UUID providerId) {
		return result.notAssignable()
			.stream()
			.filter(provider -> provider.providerId().equals(providerId))
			.flatMap(provider -> provider.blockers().stream())
			.filter(blocker -> blocker.code() == CandidateBlockerCode.PROVIDER_NOT_ELIGIBLE)
			.flatMap(blocker -> blocker.eligibilityReasons().stream())
			.filter(reason -> reason.code() == EligibilityReasonCode.CHECK_NOT_SATISFIED)
			.map(EligibilityReason::stage)
			.collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
	}

	private void assertInvalid(CandidateQuery query, String pointer, String code) {
		assertThatThrownBy(() -> search(query, true)).isInstanceOfSatisfying(InvalidAssignmentInputException.class,
				ex -> assertThat(ex.errors()).containsExactly(new InvalidAssignmentInputException.InputError(pointer, code)));
	}

	private CandidateSearchView search(CandidateQuery query, boolean viewVetting) {
		return MarketScope.call(ETHIOPIA,
				() -> this.search.search(query, new CandidateSearch.Caller(this.staffUser, viewVetting)));
	}

	private static List<UUID> ids(CandidateSearchView result) {
		return result.candidates().stream().map(Candidate::providerId).toList();
	}

	private static Candidate mine(CandidateSearchView result, UUID providerId) {
		return result.candidates()
			.stream()
			.filter(candidate -> candidate.providerId().equals(providerId))
			.findFirst()
			.orElseThrow(() -> new AssertionError(providerId + " is not a candidate: " + result));
	}

	private ProviderHoldView hold(UUID providerId, Instant startsAt, Instant endsAt) {
		return MarketScope.call(ETHIOPIA, () -> this.holds.placeForOffer(this.data.offer(), 1, providerId, startsAt,
				endsAt, NOW.plus(Duration.ofDays(1))));
	}

	private void approvedLeave(UUID providerId, LocalDate day) {
		Timestamp now = Timestamp.from(NOW);
		this.data.jdbc.sql("""
				insert into provider_leave_requests (id, market_id, provider_id, starts_on, ends_on, status,
				    requested_by_type, requested_at, version, created_at, updated_at)
				values (:id, :market, :provider, :day, :day, 'APPROVED', 'SYSTEM', :now, 0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("provider", providerId)
			.param("day", day)
			.param("now", now)
			.update();
	}

	static QueryBuilder query(UUID requestId) {
		return new QueryBuilder(requestId);
	}

	/** A REQUEST-target query for Tuesday 10:00 to 12:00, with the contract's defaults. */
	static final class QueryBuilder {

		private final UUID requestId;

		private Integer radius;

		private List<String> languages = List.of();

		private String minimumLevel;

		private boolean onlyUnflagged;

		private boolean includeNotAssignable = true;

		private CandidateSort sort = CandidateSort.SCORE;

		private Instant startsAt = STARTS;

		private Instant endsAt = ENDS;

		QueryBuilder(UUID requestId) {
			this.requestId = requestId;
		}

		QueryBuilder radius(int meters) {
			this.radius = meters;
			return this;
		}

		QueryBuilder languages(String... codes) {
			this.languages = List.of(codes);
			return this;
		}

		QueryBuilder minimumLevel(String code) {
			this.minimumLevel = code;
			return this;
		}

		QueryBuilder onlyUnflagged() {
			this.onlyUnflagged = true;
			return this;
		}

		QueryBuilder excludeNotAssignable() {
			this.includeNotAssignable = false;
			return this;
		}

		QueryBuilder sort(CandidateSort order) {
			this.sort = order;
			return this;
		}

		QueryBuilder at(Instant startsAt, Instant endsAt) {
			this.startsAt = startsAt;
			this.endsAt = endsAt;
			return this;
		}

		CandidateQuery build() {
			return new CandidateQuery(new CandidateQuery.RequestTarget(this.requestId, this.startsAt, this.endsAt, null),
					this.radius,
					this.languages, this.minimumLevel, this.onlyUnflagged, this.includeNotAssignable, this.sort,
					CandidateQuery.MAX_LIMIT);
		}

	}

}
