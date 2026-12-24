package com.homeservice.api.scheduling.agreement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Test data for the agreement integration tests: illustrative policies published through P0.20's
 * maker-checker lifecycle under a fresh policy key, agreements in the seeded Ethiopia market, and
 * the clean-up of the rows a test made.
 * <p>
 * <b>Every policy value and price here is illustrative</b> (Design §5.2, AGENTS.md rule 3), chosen
 * to exercise the rules. None of it is a business decision.
 */
final class SchedulingFixtures {

	/** The seeded Ethiopia market (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	/** The seeded announced holiday Genna (markets), whose dates tests add. */
	static final UUID GENNA = UUID.fromString("01a2a7ec-221d-7030-aec7-196d666f3ede");

	/** The payer of every agreement the fixtures make (a fake ID). */
	static final UUID PAYER = UUID.fromString("01a2a257-0000-7000-8000-00000000c0de");

	/** The payer, as an actor: a customer actor's ID is the customer's ID. */
	static final Actor CUSTOMER = Actor.customer(PAYER.toString());

	/** Another customer of the market, party to none of the fixtures' agreements. */
	static final Actor OTHER_CUSTOMER = Actor.customer("01a2a257-0000-7000-8000-00000000beef");

	static final Actor STAFF = Actor.staff("staff-test-ops");

	static final Actor PROVIDER = Actor.provider("provider-test-1");

	/** Illustrative price of one visit. */
	static final Money VISIT_PRICE = Money.of("1250.00", "ETB");

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-policy-maker"), "admin-console");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-policy-checker"), "admin-console");

	/** Illustrative: free up to 24 hours before, then 50%, and not allowed after the start. */
	static final String CANCELLATION_JSON = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "tiers": [
			   {"minNotice": "PT24H", "charge": {"type": "FREE"}, "providerCompensated": false},
			   {"minNotice": "PT0S", "charge": {"type": "PERCENTAGE_OF_PRICE", "percent": "50"},
			    "providerCompensated": true}],
			 "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": false}}
			""";

	/** Illustrative: free up to 6 hours before, then a fixed ETB 150.00, not after the start. */
	static final String RESCHEDULING_JSON = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "tiers": [
			   {"minNotice": "PT6H", "charge": {"type": "FREE"}, "providerCompensated": false},
			   {"minNotice": "PT0S", "charge": {"type": "FIXED", "amount": "150.00"}, "providerCompensated": false}],
			 "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": false}}
			""";

	/** Illustrative: half-hour steps, at most 2 hours per occurrence. */
	static final String OVERTIME_JSON = """
			{"step": "PT30M", "maximumPerOccurrence": "PT2H"}
			""";

	/** Illustrative: a 14-day trial, 3 days to replace, 10% of the monthly fee after the trial. */
	static final String REPLACEMENT_JSON = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "trialDays": 14, "replacementWithin": "P3D",
			 "afterTrial": {"type": "PERCENTAGE_OF_PRICE", "percent": "10"}}
			""";

	private final ConfigVersions versions;

	private final List<ConfigType> configTypes;

	private final JdbcClient jdbc;

	private final List<UUID> agreementIds = new ArrayList<>();

	private final List<LocalDate> holidaysAdded = new ArrayList<>();

	SchedulingFixtures(ConfigVersions versions, List<ConfigType> configTypes, JdbcClient jdbc) {
		this.versions = versions;
		this.configTypes = configTypes;
		this.jdbc = jdbc;
	}

	static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	static void inEthiopia(Runnable operation) {
		MarketScope.run(ETHIOPIA, operation);
	}

	/** A fresh policy key, so tests never see each other's policies (config versions are kept). */
	static String freshPolicyKey() {
		return "test-" + UuidV7.next();
	}

	/** Publishes the illustrative cancellation, rescheduling, overtime and replacement policies. */
	void publishIllustrativePolicies(String policyKey) {
		publish(PolicyKind.CANCELLATION, policyKey, CANCELLATION_JSON);
		publish(PolicyKind.RESCHEDULING, policyKey, RESCHEDULING_JSON);
		publish(PolicyKind.OVERTIME, policyKey, OVERTIME_JSON);
		publish(PolicyKind.REPLACEMENT, policyKey, REPLACEMENT_JSON);
	}

	ConfigVersion publish(PolicyKind kind, String policyKey, String json) {
		return publish(kind, policyKey, json, null);
	}

	/** Publishes a version taking effect at {@code effectiveFrom} (now if null). */
	ConfigVersion publish(PolicyKind kind, String policyKey, String json, @Nullable Instant effectiveFrom) {
		ConfigType type = type(kind);
		ConfigVersion draft = inEthiopia(() -> this.versions.createDraft(type, policyKey, ConfigContent.parse(json),
				"illustrative values", MAKER));
		inEthiopia(() -> this.versions.submitForApproval(type, draft.id(), effectiveFrom, MAKER));
		ConfigVersion approved = inEthiopia(() -> this.versions.approve(type, draft.id(), CHECKER));
		assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
		return approved;
	}

	/** Archives a policy version, as an administrator withdrawing it. */
	ConfigVersion archive(PolicyKind kind, ConfigVersion version) {
		return inEthiopia(() -> this.versions.archive(type(kind), version.id(),
				new ConfigAction(CHECKER.actor(), CHECKER.source(), "withdrawn in a test")));
	}

	ConfigType type(PolicyKind kind) {
		return this.configTypes.stream()
			.filter(candidate -> candidate.name().equals(kind.typeName()))
			.findFirst()
			.orElseThrow();
	}

	/** A recurring plan on Monday, Wednesday and Friday at 09:00 for 4 hours, from {@code startsOn} for 4 weeks. */
	static NewAgreement fourWeekPlan(String policyKey, LocalDate startsOn, @Nullable HolidayRule holidayRule) {
		return plan(policyKey, new ScheduleRule.Weekly(startsOn, startsOn.plusWeeks(4).minusDays(1),
				EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), LocalTime.of(9, 0),
				Duration.ofHours(4), 1), ADDIS_ABABA, holidayRule);
	}

	static NewAgreement plan(String policyKey, ScheduleRule.Weekly schedule, ZoneId zone,
			@Nullable HolidayRule holidayRule) {
		return new NewAgreement(UuidV7.next(), 1, AgreementKind.RECURRING_PLAN, PAYER, UuidV7.next(), null,
				policyKey, zone, schedule, VISIT_PRICE, holidayRule);
	}

	static NewAgreement oneTimeOrder(String policyKey, LocalDate date, LocalTime start) {
		return new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, PAYER, UuidV7.next(), null,
				policyKey, ADDIS_ABABA, new ScheduleRule.OneTime(date, start, Duration.ofHours(4)), VISIT_PRICE, null);
	}

	/** A live-out placement, Monday to Saturday 08:00 to 17:00, open-ended (Design §4). */
	static NewAgreement placement(String policyKey, LocalDate startsOn) {
		return new NewAgreement(UuidV7.next(), 1, AgreementKind.PLACEMENT, PAYER, UuidV7.next(), null, policyKey,
				ADDIS_ABABA,
				new ScheduleRule.Weekly(startsOn, null,
						EnumSet.complementOf(EnumSet.of(DayOfWeek.SUNDAY)), LocalTime.of(8, 0), Duration.ofHours(9), 1),
				Money.of("9000.00", "ETB"), null);
	}

	/** Remembers an agreement for {@link #deleteCreated()}. */
	AgreementView track(AgreementView agreement) {
		this.agreementIds.add(agreement.id());
		return agreement;
	}

	/**
	 * Deletes the agreements the test made, with their rows and timers. The status history and
	 * the published policy versions are kept for good, as everywhere.
	 */
	void deleteCreated() {
		for (UUID agreementId : this.agreementIds) {
			Map<String, Object> ids = Map.of("agreement", agreementId);
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id = :agreement OR target_id IN "
					+ "(SELECT id FROM change_requests WHERE agreement_id = :agreement)").params(ids).update();
			this.jdbc.sql("DELETE FROM change_requests WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM occurrences WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM schedules WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM agreements WHERE id = :agreement").params(ids).update();
		}
		this.agreementIds.clear();
		new ArrayList<>(this.holidaysAdded).forEach(this::removeHoliday);
	}

	/**
	 * Makes a date a public holiday in Ethiopia, as administrators announcing one would: a date of
	 * the seeded announced holiday Genna. Removed again in {@link #deleteCreated()}.
	 */
	void addHoliday(LocalDate date) {
		this.jdbc.sql("INSERT INTO public_holiday_dates (public_holiday_id, observed_on) VALUES (:holiday, :date)")
			.param("holiday", GENNA)
			.param("date", date)
			.update();
		this.holidaysAdded.add(date);
	}

	/** Takes a date added with {@link #addHoliday} off the calendar (a cancelled holiday). */
	void removeHoliday(LocalDate date) {
		this.jdbc.sql("DELETE FROM public_holiday_dates WHERE public_holiday_id = :holiday AND observed_on = :date")
			.param("holiday", GENNA)
			.param("date", date)
			.update();
		this.holidaysAdded.remove(date);
	}

	/** Design §4.3 and review M1: no two open occurrences of an agreement start at the same instant. */
	void assertNoTwoOpenVisitsAtOnce(UUID agreementId) {
		assertThat(this.jdbc.sql("""
				SELECT count(*) FROM (
				  SELECT starts_at FROM occurrences
				  WHERE agreement_id = :agreement
				    AND status IN ('SCHEDULED', 'PROVIDER_CONFIRMED', 'EN_ROUTE', 'ARRIVED', 'IN_PROGRESS')
				  GROUP BY starts_at HAVING count(*) > 1) duplicates
				""").param("agreement", agreementId).query(Long.class).single())
			.as("open occurrences sharing a start")
			.isZero();
	}

	/**
	 * Waits until the rolling generation timers due by {@code now} have run. A test that moves the
	 * clock past one would otherwise race the timer scheduler, which regenerates the agreement on
	 * its own thread (and its optimistic lock fails the test's transaction or its own). Other
	 * timers (expiry, pauses) are left alone: tests fire those deliberately.
	 */
	void awaitDueGeneration(Instant now) {
		await().atMost(Duration.ofSeconds(20)).until(() -> this.jdbc.sql("""
				SELECT count(*) FROM shared_timer
				WHERE action = :action AND status = 'SCHEDULED' AND next_attempt_at <= :now
				""")
			.param("action", OccurrenceGenerator.ACTION)
			.param("now", Timestamp.from(now))
			.query(Long.class)
			.single() == 0);
	}

	/** Puts an occurrence in another status, as a later module's transition would (test setup only). */
	void forceOccurrenceStatus(UUID occurrenceId, OccurrenceStatus status) {
		this.jdbc.sql("UPDATE occurrences SET status = :status WHERE id = :id")
			.param("status", status.name())
			.param("id", occurrenceId)
			.update();
	}

	static Set<LocalDate> dates(List<OccurrenceView> occurrences) {
		Set<LocalDate> dates = new TreeSet<>();
		occurrences.forEach(occurrence -> dates.add(occurrence.localStart().toLocalDate()));
		return dates;
	}

}
