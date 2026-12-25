package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ETHIOPIA;
import static com.homeservice.api.provider.ProviderFixtures.STAFF;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.provider.AvailabilityCalendarView.DaySource;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;
import com.homeservice.api.provider.ProviderAvailabilityView.WeeklySlot;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * The availability calendar and leave through the module's services, in Ethiopia: optimistic
 * locking of the availability, the rules the services answer with 422 or 409, the calendar's
 * precedence, the events assignment listens to, and the provider app's access to its own record
 * only.
 */
@IntegrationTest
@RecordApplicationEvents
class ProviderAvailabilityIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final LocalDate TODAY = LocalDate.parse("2027-01-10");

	static final LocalDate MONDAY = LocalDate.parse("2027-01-11");

	static final List<WeeklySlot> WEEKDAY_MORNINGS = List.of(
			new WeeklySlot(DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(12, 0)),
			new WeeklySlot(DayOfWeek.TUESDAY, LocalTime.of(8, 0), LocalTime.of(12, 0)),
			new WeeklySlot(DayOfWeek.WEDNESDAY, LocalTime.of(8, 0), LocalTime.of(12, 0)));

	@Autowired
	ApplicationContext context;

	@Autowired
	ApplicationEvents events;

	@Autowired
	TestClock clock;

	@Autowired
	ProviderSelfService self;

	ProviderFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new ProviderFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	ProviderAvailabilityService availability() {
		return this.fixtures.availability;
	}

	ProviderLeaveService leave() {
		return this.fixtures.leave;
	}

	// Availability

	@Test
	void aProviderWithoutAvailabilityHasNoneAtVersionZeroInTheCitysZone() {
		UUID id = this.fixtures.active().id();

		ProviderAvailabilityView view = inEthiopia(() -> availability().get(id));

		assertThat(view.timeZone()).isEqualTo(ZoneId.of("Africa/Addis_Ababa"));
		assertThat(view.weeklyPattern()).isEmpty();
		assertThat(view.exceptions()).isEmpty();
		assertThat(view.updatedBy()).isNull();
		assertThat(view.lockVersion()).isZero();
	}

	@Test
	void everyChangeBumpsTheVersionAndIsPublished() {
		UUID id = this.fixtures.active().id();
		this.events.clear();

		ProviderAvailabilityView first = this.fixtures.weeklyPattern(id, WEEKDAY_MORNINGS);
		ProviderAvailabilityView second = inEthiopia(() -> availability().addException(id, first.lockVersion(),
				MONDAY, ExceptionKind.DAY_OFF, List.of(), STAFF));

		assertThat(first.lockVersion()).isEqualTo(1);
		assertThat(first.weeklyPattern()).containsExactlyElementsOf(WEEKDAY_MORNINGS);
		assertThat(first.updatedBy()).isEqualTo(ProviderActor.staff(ProviderFixtures.STAFF_ID));
		assertThat(second.lockVersion()).isEqualTo(2);
		assertThat(second.exceptions()).singleElement().satisfies(exception -> {
			assertThat(exception.date()).isEqualTo(MONDAY);
			assertThat(exception.kind()).isEqualTo(ExceptionKind.DAY_OFF);
		});
		assertThat(this.events.stream(ProviderAvailabilityChanged.class))
			.filteredOn(event -> event.providerId().equals(id))
			.hasSize(2)
			.allSatisfy(event -> assertThat(event.marketId()).isEqualTo(ETHIOPIA));
	}

	@Test
	void theWeeklyPatternIsShownMondayFirstAndByStartTime() {
		UUID id = this.fixtures.active().id();
		WeeklySlot friday = new WeeklySlot(DayOfWeek.FRIDAY, LocalTime.of(8, 0), LocalTime.of(12, 0));
		WeeklySlot mondayAfternoon = new WeeklySlot(DayOfWeek.MONDAY, LocalTime.of(13, 0), LocalTime.of(17, 0));
		WeeklySlot mondayMorning = new WeeklySlot(DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(12, 0));
		WeeklySlot sunday = new WeeklySlot(DayOfWeek.SUNDAY, LocalTime.of(9, 0), LocalTime.of(11, 0));

		ProviderAvailabilityView view = this.fixtures.weeklyPattern(id,
				List.of(sunday, friday, mondayAfternoon, mondayMorning));

		assertThat(view.weeklyPattern()).containsExactly(mondayMorning, mondayAfternoon, friday, sunday);
	}

	@Test
	void aStaleVersionIsAConcurrentChange() {
		UUID id = this.fixtures.active().id();
		this.fixtures.weeklyPattern(id, WEEKDAY_MORNINGS);

		assertThatThrownBy(() -> inEthiopia(() -> availability().replaceWeeklyPattern(id, 0, List.of(), STAFF)))
			.isInstanceOf(ObjectOptimisticLockingFailureException.class);
		assertThat(inEthiopia(() -> availability().get(id)).weeklyPattern()).hasSize(3);
	}

	@Test
	void overlappingSlotsOfOneDayAreRefused() {
		UUID id = this.fixtures.active().id();
		List<WeeklySlot> overlapping = List.of(new WeeklySlot(DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(12, 0)),
				new WeeklySlot(DayOfWeek.MONDAY, LocalTime.of(11, 0), LocalTime.of(14, 0)));

		ProviderInvalidInputException refused = catchThrowableOfType(ProviderInvalidInputException.class,
				() -> inEthiopia(() -> availability().replaceWeeklyPattern(id, 0, overlapping, STAFF)));

		assertThat(refused.errors()).extracting(ProviderInvalidInputException.InputError::code)
			.containsExactly("overlapping_slots");
	}

	@Test
	void anExceptionIsForTodayOrLaterAndOnePerDate() {
		UUID id = this.fixtures.active().id();
		long version = this.fixtures.weeklyPattern(id, WEEKDAY_MORNINGS).lockVersion();

		ProviderInvalidInputException passed = catchThrowableOfType(ProviderInvalidInputException.class,
				() -> inEthiopia(() -> availability().addException(id, version, TODAY.minusDays(1), ExceptionKind.DAY_OFF,
						List.of(), STAFF)));
		long next = inEthiopia(
				() -> availability().addException(id, version, TODAY, ExceptionKind.DAY_OFF, List.of(), STAFF))
			.lockVersion();
		ProviderInvalidInputException twice = catchThrowableOfType(ProviderInvalidInputException.class,
				() -> inEthiopia(() -> availability().addException(id, next, TODAY, ExceptionKind.CHANGED_HOURS,
						List.of(new TimeSlot(LocalTime.of(9, 0), LocalTime.of(10, 0))), STAFF)));

		assertThat(passed.errors()).extracting(ProviderInvalidInputException.InputError::code)
			.containsExactly("date_passed");
		assertThat(twice.errors()).extracting(ProviderInvalidInputException.InputError::code)
			.containsExactly("exception_exists");
	}

	@Test
	void anExceptionIsRemovedOnlyFromItsOwnProvider() {
		UUID id = this.fixtures.active().id();
		UUID other = this.fixtures.active().id();
		ProviderAvailabilityView added = inEthiopia(
				() -> availability().addException(id, 0, MONDAY, ExceptionKind.DAY_OFF, List.of(), STAFF));
		UUID exception = added.exceptions().getFirst().id();

		assertThatThrownBy(() -> inEthiopia(() -> availability().removeException(other, exception, 0, STAFF)))
			.isInstanceOf(AvailabilityExceptionNotFoundException.class);
		ProviderAvailabilityView removed = inEthiopia(
				() -> availability().removeException(id, exception, added.lockVersion(), STAFF));

		assertThat(removed.exceptions()).isEmpty();
		assertThat(removed.lockVersion()).isEqualTo(added.lockVersion() + 1);
	}

	@Test
	void theCalendarAppliesLeaveThenDaysOffThenChangedHoursThenThePattern() {
		UUID id = this.fixtures.active().id();
		long version = this.fixtures.weeklyPattern(id, WEEKDAY_MORNINGS).lockVersion();
		long afterChange = inEthiopia(() -> availability().addException(id, version, MONDAY,
				ExceptionKind.CHANGED_HOURS, List.of(new TimeSlot(LocalTime.of(14, 0), LocalTime.of(16, 0))), STAFF))
			.lockVersion();
		inEthiopia(() -> availability().addException(id, afterChange, MONDAY.plusDays(1), ExceptionKind.DAY_OFF,
				List.of(), STAFF));
		this.fixtures.approvedLeave(id, MONDAY.plusDays(2), MONDAY.plusDays(2));

		AvailabilityCalendarView calendar = inEthiopia(() -> availability().calendar(id, TODAY, MONDAY.plusDays(7)));

		assertThat(calendar.days()).hasSize(9);
		assertThat(calendar.days()).extracting(AvailabilityCalendarView.Day::source)
			.containsExactly(DaySource.WEEKLY_PATTERN, DaySource.CHANGED_HOURS, DaySource.DAY_OFF, DaySource.LEAVE,
					DaySource.WEEKLY_PATTERN, DaySource.WEEKLY_PATTERN, DaySource.WEEKLY_PATTERN,
					DaySource.WEEKLY_PATTERN, DaySource.WEEKLY_PATTERN);
		assertThat(calendar.days().get(1).windows()).containsExactly(new AvailabilityWindow(
				Instant.parse("2027-01-11T11:00:00Z"), Instant.parse("2027-01-11T13:00:00Z")));
		assertThat(calendar.days().get(8).windows()).containsExactly(new AvailabilityWindow(
				Instant.parse("2027-01-18T05:00:00Z"), Instant.parse("2027-01-18T09:00:00Z")));
	}

	@Test
	void aClosedRecordHasAnEmptyCalendarAndCannotChangeItsAvailability() {
		UUID id = this.fixtures.active().id();
		this.fixtures.weeklyPattern(id, WEEKDAY_MORNINGS);
		this.fixtures.forceStatus(id, ProviderStatus.OFFBOARDED);

		AvailabilityCalendarView calendar = inEthiopia(() -> availability().calendar(id, MONDAY, MONDAY));

		assertThat(calendar.days()).singleElement().satisfies(day -> assertThat(day.windows()).isEmpty());
		assertThatThrownBy(() -> inEthiopia(() -> availability().replaceWeeklyPattern(id, 1, List.of(), STAFF)))
			.isInstanceOf(ProviderStateConflictException.class);
	}

	// Leave

	@Test
	void leaveMustEndAfterItStartsStartTodayOrLaterAndNotOverlapOpenLeave() {
		UUID id = this.fixtures.active().id();
		this.fixtures.leaveRequest(id, MONDAY, MONDAY.plusDays(4));

		assertThat(leaveRefusal(id, MONDAY.plusDays(3), MONDAY.plusDays(2))).isEqualTo("ends_before_start");
		assertThat(leaveRefusal(id, TODAY.minusDays(1), TODAY)).isEqualTo("starts_on_passed");
		assertThat(leaveRefusal(id, MONDAY.plusDays(4), MONDAY.plusDays(6))).isEqualTo("leave_overlaps");
		// Leave next to it, and leave overlapping a declined request, are accepted.
		this.fixtures.leaveRequest(id, MONDAY.plusDays(5), MONDAY.plusDays(6));
	}

	private String leaveRefusal(UUID providerId, LocalDate startsOn, LocalDate endsOn) {
		return catchThrowableOfType(ProviderInvalidInputException.class,
				() -> this.fixtures.leaveRequest(providerId, startsOn, endsOn))
			.errors()
			.getFirst()
			.code();
	}

	@Test
	void anApplicantCannotRequestLeave() {
		UUID id = this.fixtures.applicant().id();

		assertThatThrownBy(() -> this.fixtures.leaveRequest(id, MONDAY, MONDAY))
			.isInstanceOf(ProviderStateConflictException.class);
	}

	@Test
	void approvingPublishesTheDecisionAndTheAvailabilityChange() {
		UUID id = this.fixtures.active().id();
		LeaveRequestView requested = this.fixtures.leaveRequest(id, MONDAY, MONDAY.plusDays(1));
		this.events.clear();

		LeaveRequestView approved = inEthiopia(
				() -> leave().approve(requested.id(), requested.lockVersion(), "Test note", "Enjoy", STAFF));

		assertThat(approved.status()).isEqualTo(LeaveRequestStatus.APPROVED);
		assertThat(approved.decidedBy()).isEqualTo(ProviderActor.staff(ProviderFixtures.STAFF_ID));
		assertThat(approved.decidedAt()).isEqualTo(NOW);
		assertThat(approved.messageToProvider()).isEqualTo("Enjoy");
		assertThat(this.events.stream(ProviderLeaveRequestDecided.class))
			.singleElement()
			.satisfies(event -> assertThat(event.status()).isEqualTo(LeaveRequestStatus.APPROVED));
		assertThat(this.events.stream(ProviderAvailabilityChanged.class))
			.singleElement()
			.satisfies(event -> assertThat(event.providerId()).isEqualTo(id));
	}

	@Test
	void leaveThatHasStartedCanNoLongerBeApprovedButStaffMayStillCancelIt() {
		UUID id = this.fixtures.active().id();
		LeaveRequestView requested = this.fixtures.leaveRequest(id, MONDAY, MONDAY.plusDays(2));
		LeaveRequestView approved = this.fixtures.approvedLeave(id, MONDAY.plusDays(3), MONDAY.plusDays(5));
		// Wednesday 13 January 2027 in Addis Ababa.
		this.clock.fixAt(Instant.parse("2027-01-13T06:00:00Z"));

		assertThatThrownBy(() -> inEthiopia(() -> leave().approve(requested.id(), requested.lockVersion(), null, null,
				STAFF)))
			.isInstanceOf(ProviderStateConflictException.class);
		this.clock.fixAt(Instant.parse("2027-01-15T06:00:00Z"));
		Actor provider = Actor.provider(UuidV7.next().toString());
		assertThatThrownBy(() -> inEthiopia(() -> leave().cancel(approved.id(), approved.lockVersion(), null, null,
				provider)))
			.isInstanceOf(ProviderStateConflictException.class);
		LeaveRequestView cancelled = inEthiopia(
				() -> leave().cancel(approved.id(), approved.lockVersion(), null, null, STAFF));

		assertThat(cancelled.status()).isEqualTo(LeaveRequestStatus.CANCELLED);
	}

	/** Monday 11 January 2027, 09:00 in Addis Ababa: MONDAY's own day. */
	static final Instant ON_MONDAY = Instant.parse("2027-01-11T06:00:00Z");

	@Test
	void onItsFirstDayApprovedLeaveHasStartedAndTheProviderCanNoLongerCancelIt() {
		UUID id = this.fixtures.active().id();
		LeaveRequestView approved = this.fixtures.approvedLeave(id, MONDAY, MONDAY.plusDays(1));
		this.clock.fixAt(ON_MONDAY);
		Actor provider = Actor.provider(UuidV7.next().toString());

		assertThatThrownBy(() -> inEthiopia(() -> leave().cancel(approved.id(), approved.lockVersion(), null, null,
				provider)))
			.isInstanceOf(ProviderStateConflictException.class);
		// Staff may still cancel it, as leave that has started.
		assertThat(inEthiopia(() -> leave().cancel(approved.id(), approved.lockVersion(), null, null, STAFF)).status())
			.isEqualTo(LeaveRequestStatus.CANCELLED);
	}

	@Test
	void theDayBeforeItStartsTheProviderMayCancelApprovedLeaveAndTheApprovalsMessageIsKept() {
		UUID id = this.fixtures.active().id();
		LeaveRequestView requested = this.fixtures.leaveRequest(id, MONDAY, MONDAY.plusDays(1));
		LeaveRequestView approved = inEthiopia(
				() -> leave().approve(requested.id(), requested.lockVersion(), "Test note", "Test message", STAFF));

		LeaveRequestView cancelled = inEthiopia(() -> leave().cancel(approved.id(), approved.lockVersion(), null, null,
				Actor.provider(UuidV7.next().toString())));

		assertThat(cancelled.status()).isEqualTo(LeaveRequestStatus.CANCELLED);
		assertThat(cancelled.decidedBy()).isEqualTo(ProviderActor.PROVIDER);
		assertThat(cancelled.decisionNote()).isEqualTo("Test note");
		assertThat(cancelled.messageToProvider()).isEqualTo("Test message");
	}

	@Test
	void leaveStartingTodayCanStillBeApproved() {
		UUID id = this.fixtures.active().id();
		LeaveRequestView requested = this.fixtures.leaveRequest(id, MONDAY, MONDAY);
		this.clock.fixAt(ON_MONDAY);

		assertThat(inEthiopia(() -> leave().approve(requested.id(), requested.lockVersion(), null, null, STAFF))
			.status()).isEqualTo(LeaveRequestStatus.APPROVED);
	}

	@Test
	void endingARecordCancelsApprovedLeaveOnlyUntilTheDayBeforeItStarts() {
		UUID id = this.fixtures.active().id();
		LeaveRequestView startsToday = this.fixtures.approvedLeave(id, MONDAY, MONDAY);
		LeaveRequestView startsTomorrow = this.fixtures.approvedLeave(id, MONDAY.plusDays(1), MONDAY.plusDays(1));
		LeaveRequestView requested = this.fixtures.leaveRequest(id, MONDAY.plusDays(3), MONDAY.plusDays(3));
		this.clock.fixAt(ON_MONDAY);

		inEthiopia(() -> this.fixtures.providers.offboard(id, this.fixtures.lockVersion(id), "Test reason", STAFF,
				ProviderFixtures.ALL));

		assertThat(this.fixtures.leaveStatusOf(startsToday.id())).isEqualTo("APPROVED");
		assertThat(this.fixtures.leaveStatusOf(startsTomorrow.id())).isEqualTo("CANCELLED");
		assertThat(this.fixtures.leaveStatusOf(requested.id())).isEqualTo("CANCELLED");
	}

	@Test
	void theDatabaseRefusesOverlappingOpenLeave() {
		UUID id = this.fixtures.active().id();
		insertLeave(id, MONDAY, MONDAY.plusDays(2), "REQUESTED");
		// A cancelled request does not count.
		insertLeave(id, MONDAY.plusDays(1), MONDAY.plusDays(1), "CANCELLED");

		assertThatThrownBy(() -> insertLeave(id, MONDAY.plusDays(2), MONDAY.plusDays(4), "REQUESTED"))
			.isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
			.hasMessageContaining("provider_leave_requests_no_overlap");
	}

	private void insertLeave(UUID providerId, LocalDate startsOn, LocalDate endsOn, String status) {
		this.fixtures.jdbc.sql("""
				insert into provider_leave_requests (id, market_id, provider_id, starts_on, ends_on, status,
				    requested_by_type, requested_at, version, created_at, updated_at)
				values (:id, :market, :provider, :startsOn, :endsOn, :status, 'SYSTEM', :now, 0, :now, :now)
				""")
			.param("id", UuidV7.next())
			.param("market", ETHIOPIA)
			.param("provider", providerId)
			.param("startsOn", startsOn)
			.param("endsOn", endsOn)
			.param("status", status)
			.param("now", java.sql.Timestamp.from(NOW))
			.update();
	}

	@Test
	void theQueueShowsRequestedLeaveByStartDate() {
		UUID first = this.fixtures.active().id();
		UUID second = this.fixtures.active().id();
		LeaveRequestView later = this.fixtures.leaveRequest(first, MONDAY.plusDays(7), MONDAY.plusDays(7));
		LeaveRequestView sooner = this.fixtures.leaveRequest(second, MONDAY, MONDAY);
		this.fixtures.approvedLeave(second, MONDAY.plusDays(1), MONDAY.plusDays(1));

		LeaveRequestPage page = inEthiopia(() -> leave().queue(null, null, 1));
		LeaveRequestPage next = inEthiopia(() -> leave().queue(null, page.nextCursor(), 1));

		assertThat(page.items()).extracting(LeaveRequestView::id).containsExactly(sooner.id());
		assertThat(next.items()).extracting(LeaveRequestView::id).containsExactly(later.id());
		assertThat(next.nextCursor()).isNull();
	}

	// The provider app

	@Test
	void aProviderSeesAndChangesOnlyTheirOwnRecord() {
		UUID mine = this.fixtures.active().id();
		UUID theirs = this.fixtures.active().id();
		UUID account = UuidV7.next();
		linkAccount(mine, account);
		LeaveRequestView theirLeave = this.fixtures.leaveRequest(theirs, MONDAY, MONDAY);
		ProviderAvailabilityView theirAvailability = inEthiopia(
				() -> availability().addException(theirs, 0, MONDAY, ExceptionKind.DAY_OFF, List.of(), STAFF));

		LeaveRequestView myLeave = inEthiopia(() -> this.self.requestLeave(account, MONDAY, MONDAY, null));

		assertThat(inEthiopia(() -> this.self.profile(account)).provider().id()).isEqualTo(mine);
		assertThat(myLeave.providerId()).isEqualTo(mine);
		assertThat(myLeave.requestedBy()).isEqualTo(ProviderActor.PROVIDER);
		assertThat(inEthiopia(() -> this.self.leaveRequests(account, null, 50)).items()).extracting(LeaveRequestView::id)
			.containsExactly(myLeave.id());
		assertThatThrownBy(() -> inEthiopia(() -> this.self.cancelLeave(account, theirLeave.id(), 0)))
			.isInstanceOf(LeaveRequestNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.self.removeException(account,
				theirAvailability.exceptions().getFirst().id(), 0)))
			.isInstanceOf(AvailabilityExceptionNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.self.profile(UuidV7.next())))
			.isInstanceOf(ProviderNotFoundException.class);
	}

	private void linkAccount(UUID providerId, UUID accountId) {
		this.fixtures.jdbc.sql("update providers set account_id = :account where id = :id")
			.param("account", accountId)
			.param("id", providerId)
			.update();
	}

}
