package com.homeservice.api.fulfilment;

import static com.homeservice.api.fulfilment.FulfilmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceStatusChanged;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The visit day through fulfilment's published services (P1.E1a; fulfilment.yaml VISIT-DAY
 * TRANSITIONS, CHECK-IN CODE, GPS FIXES, LATE CHECK-IN, OFFLINE AND RETRIES): the check-in code and its
 * limits, the late check-in alert, the GPS fallback and its verification, the provider's and staff's
 * steps, the alerts and the Idempotency-Key. The limits are the test profile's (the market's
 * ILLUSTRATIVE values): 5 wrong attempts lock code check-in for 15 minutes, 10 disable it for the
 * visit, 10 an hour per provider; 3 before an accepted code raise a review alert; the alert comes 15
 * minutes after the start.
 */
@IntegrationTest
class VisitDayIntegrationTest {

	/** Wednesday 1 June 2033, 09:00 in Addis Ababa. */
	static final Instant START = Instant.parse("2033-06-01T06:00:00Z");

	static final Duration LENGTH = Duration.ofHours(3);

	static final UUID STAFF_USER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1a02");

	@Autowired
	ApplicationContext context;

	@Autowired
	ProviderVisitService providerVisits;

	@Autowired
	StaffVisitService staffVisits;

	@Autowired
	CustomerVisitService customerVisits;

	@Autowired
	AgreementService agreements;

	@Autowired
	Timers timers;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	FulfilmentTestData data;

	UUID customer;

	UUID occurrence;

	UUID leadAccount;

	UUID helperAccount;

	FulfilmentTestData.Team team;

	@BeforeEach
	void setUp() {
		this.data = new FulfilmentTestData(this.context);
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		this.customer = UuidV7.next();
		this.leadAccount = UuidV7.next();
		this.helperAccount = UuidV7.next();
		UUID lead = this.data.provider(this.leadAccount, "Lead");
		UUID helper = this.data.provider(this.helperAccount, "Helper");
		this.occurrence = visit();
		this.team = this.data.team(this.occurrence, lead, helper);
		this.data.confirm(this.occurrence);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// ---- The check-in code ----

	@Test
	void aWrongCodeIsRejectedThenLockedThenDisabled() {
		at(START.minus(Duration.ofMinutes(50)));
		String code = code(this.occurrence);
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code))).isInstanceOf(CheckInCodeInvalidException.class);
		}
		assertThat(wrongAttempts(this.occurrence)).isEqualTo(5);
		assertThat(alerts(this.occurrence)).containsEntry("CHECK_IN_CODE_LOCKED", "OPEN");
		// Locked for the lock period: even the right code is not compared, and not counted.
		assertThatThrownBy(() -> checkIn(this.occurrence, code)).isInstanceOfSatisfying(CheckInCodeLockedException.class,
				locked -> assertThat(locked.retryAfter()).isEqualTo(Duration.ofMinutes(15)));
		assertThat(wrongAttempts(this.occurrence)).isEqualTo(5);
		assertThat(inMarket(() -> this.customerVisits.checkInCode(this.customer, this.occurrence)).lockedUntil())
			.isEqualTo(START.minus(Duration.ofMinutes(35)));

		at(START.minus(Duration.ofMinutes(35)));
		for (int attempt = 6; attempt <= 10; attempt++) {
			assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code))).isInstanceOf(CheckInCodeInvalidException.class);
		}
		// The visit's total cap: code check-in is off for good, GPS remains.
		assertThat(alerts(this.occurrence)).containsEntry("CHECK_IN_CODE_DISABLED", "OPEN")
			.containsEntry("PROVIDER_CODE_LIMIT_REACHED", "OPEN");
		assertThatThrownBy(() -> checkIn(this.occurrence, code)).isInstanceOf(CheckInCodeDisabledException.class);
		assertThat(inMarket(() -> this.customerVisits.checkInCode(this.customer, this.occurrence)).disabled()).isTrue();
		ProviderVisitView arrived = gpsCheckIn(this.occurrence, key());
		assertThat(arrived.occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
		assertThat(wrongAttempts(this.occurrence)).isEqualTo(10);
	}

	@Test
	void theRightCodeAfterWrongOnesIsAcceptedAndReviewed() {
		at(START.minus(Duration.ofMinutes(30)));
		String code = code(this.occurrence);
		for (int attempt = 1; attempt <= 3; attempt++) {
			assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code))).isInstanceOf(CheckInCodeInvalidException.class);
		}
		ProviderVisitView arrived = checkIn(this.occurrence, code);
		assertThat(arrived.occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
		assertThat(arrived.checkIn()).isNotNull();
		assertThat(arrived.checkIn().verification()).isEqualTo(CheckInVerification.VERIFIED);
		assertThat(alerts(this.occurrence)).containsEntry("CHECK_IN_AFTER_WRONG_CODES", "OPEN")
			.doesNotContainKey("CHECK_IN_CODE_LOCKED");
		// The code is spent.
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.checkInCode(this.customer, this.occurrence)))
			.isInstanceOf(FulfilmentStateConflictException.class);
	}

	@Test
	void theProviderHourlyLimitCountsWrongAttemptsAcrossVisits() {
		UUID lead = this.team.leadProviderId();
		UUID second = visit();
		this.data.team(second, lead);
		this.data.confirm(second);
		UUID third = visit();
		this.data.team(third, lead);
		this.data.confirm(third);
		at(START.minus(Duration.ofMinutes(30)));
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code(this.occurrence))))
				.isInstanceOf(CheckInCodeInvalidException.class);
		}
		at(START.minus(Duration.ofMinutes(20)));
		for (int attempt = 6; attempt <= 10; attempt++) {
			assertThatThrownBy(() -> checkIn(second, wrong(code(second)))).isInstanceOf(CheckInCodeInvalidException.class);
		}
		assertThat(alerts(second)).containsEntry("PROVIDER_CODE_LIMIT_REACHED", "OPEN");
		assertThat(alerts(this.occurrence)).doesNotContainKey("PROVIDER_CODE_LIMIT_REACHED");
		// A third visit's right code is not compared within the hour of the provider's first wrong attempt.
		assertThatThrownBy(() -> checkIn(third, code(third))).isInstanceOfSatisfying(CheckInCodeLockedException.class,
				locked -> assertThat(locked.retryAfter()).isEqualTo(Duration.ofMinutes(50)));
		assertThat(wrongAttempts(third)).isZero();
		at(START.plus(Duration.ofMinutes(31)));
		assertThat(checkIn(third, code(third)).occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
	}

	@Test
	void aRefusedRequestIsNeitherComparedNorCounted() {
		String code = code(this.occurrence);
		at(START.minus(Duration.ofMinutes(61)));
		assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code))).isInstanceOf(CheckInWindowException.class);
		at(START.minus(Duration.ofMinutes(30)));
		// A helper, a provider of another visit, and an unknown helper assignment.
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.checkIn(this.helperAccount, this.occurrence,
				codeCheckIn(wrong(code), Set.of()), key(), path(this.occurrence))))
			.isInstanceOf(NotVisitLeadException.class);
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.checkIn(UuidV7.next(), this.occurrence,
				codeCheckIn(wrong(code), Set.of()), key(), path(this.occurrence))))
			.isInstanceOf(VisitNotFoundException.class);
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence,
				codeCheckIn(wrong(code), Set.of(UuidV7.next())), key(), path(this.occurrence))))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		assertThat(wrongAttempts(this.occurrence)).isZero();

		ProviderVisitView arrived = inMarket(() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence,
				codeCheckIn(code, Set.of(this.team.helperAssignmentIds().getFirst())), key(), path(this.occurrence)));
		assertThat(arrived.occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
		assertThat(alerts(this.occurrence)).isEmpty();
		StaffVisitView staff = inMarket(() -> this.staffVisits.get(this.occurrence));
		assertThat(staff.assignments()).extracting(StaffVisitView.Member::attendance)
			.containsExactly(Attendance.PRESENT, Attendance.PRESENT);
		assertThat(staff.checkIn()).isNotNull();
		assertThat(staff.checkIn().late()).isFalse();
		assertThat(staff.checkIn().method()).isEqualTo(CheckInMethod.CODE);
		// Checked in: a second check-in is a state conflict.
		assertThatThrownBy(() -> checkIn(this.occurrence, code)).isInstanceOf(FulfilmentStateConflictException.class);
	}

	@Test
	void theQrValueChecksInAsTheCodeDoes() {
		at(START.minus(Duration.ofMinutes(10)));
		CheckInCodeView shown = inMarket(() -> this.customerVisits.checkInCode(this.customer, this.occurrence));
		assertThat(shown.code()).matches("^[0-9]{4}$");
		assertThat(shown.qrValue()).matches("^[A-Za-z0-9_-]{22,64}$");
		assertThat(shown.validFrom()).isEqualTo(START.minus(Duration.ofMinutes(60)));
		assertThat(shown.validUntil()).isEqualTo(START.plus(LENGTH));
		String wrongQr = (shown.qrValue().charAt(0) == 'A' ? "B" : "A") + shown.qrValue().substring(1);
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence,
				new ProviderCheckIn(CheckInMethod.QR, wrongQr, null, null, Set.of(), null), key(), path(this.occurrence))))
			.isInstanceOf(CheckInCodeInvalidException.class);
		ProviderVisitView arrived = inMarket(() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence,
				new ProviderCheckIn(CheckInMethod.QR, shown.qrValue(), null, null, Set.of(), null), key(),
				path(this.occurrence)));
		assertThat(arrived.checkIn()).isNotNull();
		assertThat(arrived.checkIn().method()).isEqualTo(CheckInMethod.QR);
	}

	@Test
	void theCheckInCodeIsTheRecipientsOnly() {
		UUID payer = UuidV7.next();
		UUID recipient = UuidV7.next();
		UUID gift = visitFor(payer, recipient, this.team.leadProviderId());
		at(START.minus(Duration.ofMinutes(10)));
		assertThat(inMarket(() -> this.customerVisits.checkInCode(recipient, gift)).code()).matches("^[0-9]{4}$");
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.checkInCode(payer, gift)))
			.isInstanceOf(AccessNotPermittedException.class);
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.checkInCode(UuidV7.next(), gift)))
			.isInstanceOf(OccurrenceNotFoundException.class);
	}

	@Test
	void aBusinessAgreementIssuesNoCheckInCodeUntilMembershipsAreChecked() {
		UUID requester = UuidV7.next();
		UUID visit = visitFor(requester, requester, this.team.leadProviderId());
		this.data.onBusinessAccount(visit);
		at(START.minus(Duration.ofMinutes(10)));
		// Fails closed until P1.X1/X3 check the ACTIVE REQUESTER membership (#101, Q22).
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.checkInCode(requester, visit)))
			.isInstanceOf(OccurrenceNotFoundException.class);
	}

	@Test
	void aRecipientWithoutAnAccountGetsNoCodeAndTheLeadChecksInByGps() {
		UUID payer = UuidV7.next();
		UUID gift = visitWithRequestRecipient(payer, FulfilmentTestData.CONTACT_RECIPIENT);
		at(START.minus(Duration.ofMinutes(10)));
		// Q19: the payer (the agreement's recipient on main) is answered as the payer of any gift.
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.checkInCode(payer, gift)))
			.isInstanceOf(AccessNotPermittedException.class);
		// Code and QR check-in are off: refused before any comparison, and nothing is counted.
		assertThatThrownBy(() -> checkIn(gift, "0000")).isInstanceOf(CheckInCodeDisabledException.class);
		ProviderCheckIn qr = new ProviderCheckIn(CheckInMethod.QR, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", null, null,
				Set.of(), null);
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.checkIn(this.leadAccount, gift, qr, key(),
				path(gift))))
			.isInstanceOf(CheckInCodeDisabledException.class);
		assertThat(wrongAttempts(gift)).isZero();
		assertThat(inMarket(() -> this.staffVisits.get(gift)).checkInAttempts().codeCheckInDisabled()).isTrue();
		assertThat(gpsCheckIn(gift, key()).checkIn().verification()).isEqualTo(CheckInVerification.PENDING_VERIFICATION);
	}

	@Test
	void anAccountNamedOnTheRequestButNotOnTheAgreementGetsNoCodeEither() {
		UUID payer = UuidV7.next();
		UUID other = UuidV7.next();
		// Booking's Q14 placeholder: the agreement's recipient is the payer, the request names another account.
		UUID gift = visitWithRequestRecipient(payer,
				"{\"type\": \"CUSTOMER\", \"customerId\": \"" + other + "\"}");
		at(START.minus(Duration.ofMinutes(10)));
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.checkInCode(payer, gift)))
			.isInstanceOf(AccessNotPermittedException.class);
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.checkInCode(other, gift)))
			.isInstanceOf(OccurrenceNotFoundException.class);
		assertThatThrownBy(() -> checkIn(gift, "0000")).isInstanceOf(CheckInCodeDisabledException.class);
		assertThat(wrongAttempts(gift)).isZero();
	}

	// ---- The late check-in alert ----

	@Test
	void aLateCheckInRaisesAnAlertFifteenMinutesAfterTheStart() {
		Timer late = lateTimer(this.occurrence);
		assertThat(late.dueAt()).isEqualTo(START.plus(Duration.ofMinutes(15)));
		assertThat(late.idempotencyKey()).isEqualTo("fulfilment.late-check-in:" + this.occurrence);

		at(START.plus(Duration.ofMinutes(15)));
		await().atMost(Duration.ofSeconds(30)).until(() -> alerts(this.occurrence).containsKey("LATE_CHECK_IN"));
		assertThat(alerts(this.occurrence)).containsEntry("LATE_CHECK_IN", "OPEN");

		at(START.plus(Duration.ofMinutes(20)));
		checkIn(this.occurrence, code(this.occurrence));
		assertThat(alerts(this.occurrence)).containsEntry("LATE_CHECK_IN", "RESOLVED");
		assertThat(outcome(this.occurrence, "LATE_CHECK_IN")).isEqualTo("CHECKED_IN_LATE");
		assertThat(inMarket(() -> this.staffVisits.get(this.occurrence)).checkIn().late()).isTrue();
	}

	@Test
	void noAlertIsRaisedForAnOccurrenceNoLongerWaitingForItsProvider() {
		// Released back to SCHEDULED (no provider): the timer stays, and its handler re-checks.
		this.data.status(this.occurrence, OccurrenceStatus.SCHEDULED);
		at(START.plus(Duration.ofMinutes(16)));
		await().atMost(Duration.ofSeconds(30)).until(() -> lateTimer(this.occurrence).status() == TimerStatus.FIRED);
		assertThat(alerts(this.occurrence)).isEmpty();
	}

	@Test
	void noAlertIsRaisedForAVisitCheckedInInTime() {
		at(START.minus(Duration.ofMinutes(5)));
		checkIn(this.occurrence, code(this.occurrence));
		at(START.plus(Duration.ofMinutes(16)));
		await().atMost(Duration.ofSeconds(30)).until(() -> lateTimer(this.occurrence).status() == TimerStatus.FIRED);
		assertThat(alerts(this.occurrence)).isEmpty();
	}

	// ---- The GPS fallback ----

	@Test
	void aGpsCheckInWaitsForOperations() {
		at(START.minus(Duration.ofMinutes(10)));
		ProviderVisitView arrived = gpsCheckIn(this.occurrence, key());
		assertThat(arrived.occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
		assertThat(arrived.checkIn().verification()).isEqualTo(CheckInVerification.PENDING_VERIFICATION);
		assertThat(alerts(this.occurrence)).containsEntry("CHECK_IN_NEEDS_VERIFICATION", "OPEN");
		StaffVisitView pending = inMarket(() -> this.staffVisits.get(this.occurrence));
		StaffVisitView.GpsEvidence gps = pending.checkIn().gps();
		assertThat(gps).isNotNull();
		assertThat(gps.accuracyMeters()).isEqualTo(13);
		assertThat(gps.distanceMeters()).isBetween(80, 140);
		assertThat(gps.delayed()).isFalse();
		assertThat(gps.locationRetainedUntil()).isEqualTo(START.minus(Duration.ofMinutes(10)).plus(Duration.ofDays(30)));
		List<GpsFixView> fixes = inMarket(() -> this.staffVisits.gpsFixes(this.occurrence, STAFF_USER));
		assertThat(fixes).singleElement().satisfies(fix -> {
			assertThat(fix.latitude()).isEqualByComparingTo("8.99512");
			assertThat(fix.longitude()).isEqualByComparingTo("38.80088");
			assertThat(fix.sourceId()).isEqualTo(pending.checkIn().id());
		});

		at(START);
		StaffVisitView verified = inMarket(() -> this.staffVisits.decideCheckIn(this.occurrence, pending.lockVersion(),
				true, "Customer confirmed by phone", STAFF_USER));
		assertThat(verified.checkIn().verification()).isEqualTo(CheckInVerification.VERIFIED);
		assertThat(verified.checkIn().decidedByStaffId()).isEqualTo(STAFF_USER);
		assertThat(outcome(this.occurrence, "CHECK_IN_NEEDS_VERIFICATION")).isEqualTo("CHECK_IN_VERIFIED");
		// The coordinates are kept for the shorter retention once decided.
		Timer purge = inMarket(() -> this.timers.findByTarget(TimerTarget.of(FulfilmentRecords.GPS_FIX, gps.fixId())))
			.getFirst();
		assertThat(purge.dueAt()).isEqualTo(START.plus(Duration.ofDays(14)));
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.decideCheckIn(this.occurrence,
				verified.lockVersion(), false, "Again", STAFF_USER)))
			.isInstanceOf(FulfilmentStateConflictException.class);
	}

	@Test
	void aRejectedGpsCheckInMakesTheVisitMissed() {
		at(START.minus(Duration.ofMinutes(10)));
		gpsCheckIn(this.occurrence, key());
		at(START);
		inMarket(() -> this.providerVisits.start(this.leadAccount, this.occurrence, null, key(), path(this.occurrence)));
		long version = inMarket(() -> this.staffVisits.get(this.occurrence)).lockVersion();
		StaffVisitView rejected = inMarket(() -> this.staffVisits.decideCheckIn(this.occurrence, version, false,
				"Provider was not at the address", STAFF_USER));
		assertThat(rejected.occurrenceStatus()).isEqualTo(OccurrenceStatus.MISSED);
		assertThat(rejected.checkIn().verification()).isEqualTo(CheckInVerification.REJECTED);
		assertThat(outcome(this.occurrence, "CHECK_IN_NEEDS_VERIFICATION")).isEqualTo("CHECK_IN_REJECTED");
	}

	@Test
	void aGpsFixFromBeforeTheWindowIsRefused() {
		at(START.minus(Duration.ofMinutes(10)));
		ProviderCheckIn stale = new ProviderCheckIn(CheckInMethod.GPS, null,
				new ProviderCheckIn.GpsFix(8.9951, 38.8008, 10, START.minus(Duration.ofMinutes(61))),
				GpsFallbackReason.NO_NETWORK, Set.of(), null);
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence, stale,
				key(), path(this.occurrence))))
			.isInstanceOfSatisfying(InvalidFulfilmentInputException.class,
					invalid -> assertThat(invalid.errors()).extracting(InvalidFulfilmentInputException.InputError::code)
						.containsExactly("gps_fix_stale"));
	}

	@Test
	void aGpsFixFromTheFutureIsRefused() {
		at(START.minus(Duration.ofMinutes(10)));
		ProviderCheckIn ahead = new ProviderCheckIn(CheckInMethod.GPS, null,
				new ProviderCheckIn.GpsFix(8.9951, 38.8008, 10, START.minus(Duration.ofMinutes(7))),
				GpsFallbackReason.NO_NETWORK, Set.of(), null);
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.checkIn(this.leadAccount, this.occurrence, ahead,
				key(), path(this.occurrence))))
			.isInstanceOfSatisfying(InvalidFulfilmentInputException.class,
					invalid -> assertThat(invalid.errors()).extracting(InvalidFulfilmentInputException.InputError::code)
						.containsExactly("gps_fix_stale"));
	}

	@Test
	void aCheckInAfterTheVisitsEndIsRefused() {
		at(START.minus(Duration.ofMinutes(10)));
		String code = code(this.occurrence);
		at(START.plus(LENGTH).plusSeconds(1));
		assertThatThrownBy(() -> checkIn(this.occurrence, code)).isInstanceOf(CheckInWindowException.class);
		assertThatThrownBy(() -> gpsCheckIn(this.occurrence, key())).isInstanceOf(CheckInWindowException.class);
		at(START.plus(LENGTH));
		assertThat(checkIn(this.occurrence, code).occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
	}

	@Test
	void concurrentWrongCodesOnSeveralVisitsStayWithinTheProvidersHourlyLimit() throws Exception {
		UUID lead = this.team.leadProviderId();
		List<UUID> visits = new ArrayList<>(List.of(this.occurrence));
		for (int i = 0; i < 3; i++) {
			UUID another = visit();
			this.data.team(another, lead);
			this.data.confirm(another);
			visits.add(another);
		}
		at(START.minus(Duration.ofMinutes(30)));
		Map<UUID, String> codes = new HashMap<>();
		visits.forEach(visit -> codes.put(visit, code(visit)));
		ExecutorService pool = Executors.newFixedThreadPool(20);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<String>> answers = new ArrayList<>();
		try {
			for (UUID visit : visits) {
				for (int i = 0; i < 5; i++) {
					answers.add(pool.submit(() -> {
						go.await();
						try {
							checkIn(visit, wrong(codes.get(visit)));
							return "accepted";
						}
						catch (RuntimeException ex) {
							return ex.getClass().getSimpleName();
						}
					}));
				}
			}
			go.countDown();
			List<String> outcomes = new ArrayList<>();
			for (Future<String> answer : answers) {
				outcomes.add(answer.get(60, TimeUnit.SECONDS));
			}
			// 10 an hour (test profile): exactly 10 compared and counted, every other one refused with 429.
			assertThat(outcomes).filteredOn("CheckInCodeInvalidException"::equals).hasSize(10);
			assertThat(outcomes).filteredOn("CheckInCodeLockedException"::equals).hasSize(10);
			assertThat(this.data.jdbc()
				.sql("SELECT count(*) FROM fulfilment_check_in_attempts WHERE provider_id = :provider")
				.param("provider", lead)
				.query(Long.class)
				.single()).isEqualTo(10L);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void aLockedAnswerIsNotKeptForARetry() {
		at(START.minus(Duration.ofMinutes(50)));
		String code = code(this.occurrence);
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code))).isInstanceOf(CheckInCodeInvalidException.class);
		}
		String retried = key();
		assertThatThrownBy(() -> checkIn(this.occurrence, code, retried)).isInstanceOf(CheckInCodeLockedException.class);
		// Once the lock has passed, the same key is handled again instead of answering 429 again.
		at(START.minus(Duration.ofMinutes(35)));
		assertThat(checkIn(this.occurrence, code, retried).occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
	}

	// ---- The provider's steps ----

	@Test
	void aLeadWhoseRecordIsNotActiveIsRefusedEveryStep() {
		at(START.minus(Duration.ofMinutes(30)));
		String code = code(this.occurrence);
		this.data.providerStatus(this.team.leadProviderId(), "SUSPENDED");
		assertThat(view().allowedActions()).isEmpty();
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.depart(this.leadAccount, this.occurrence, null,
				key(), path(this.occurrence))))
			.isInstanceOf(FulfilmentStateConflictException.class);
		assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code))).isInstanceOf(FulfilmentStateConflictException.class);
		assertThatThrownBy(() -> gpsCheckIn(this.occurrence, key())).isInstanceOf(FulfilmentStateConflictException.class);
		assertThat(wrongAttempts(this.occurrence)).isZero();
		assertThat(view().occurrenceStatus()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);

		this.data.providerStatus(this.team.leadProviderId(), "ACTIVE");
		assertThat(checkIn(this.occurrence, code).occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
	}

	@Test
	void theLeadGoesThroughTheVisitDay() {
		at(START.minus(Duration.ofMinutes(181)));
		assertThat(view().allowedActions()).isEmpty();
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.depart(this.leadAccount, this.occurrence, null,
				key(), path(this.occurrence))))
			.isInstanceOf(CheckInWindowException.class);
		at(START.minus(Duration.ofMinutes(120)));
		assertThat(view().allowedActions()).containsExactly(VisitAction.DEPART);
		ProviderVisitView enRoute = inMarket(() -> this.providerVisits.depart(this.leadAccount, this.occurrence,
				START.minus(Duration.ofMinutes(121)), key(), path(this.occurrence)));
		assertThat(enRoute.occurrenceStatus()).isEqualTo(OccurrenceStatus.EN_ROUTE);
		assertThat(enRoute.departedAt()).isEqualTo(START.minus(Duration.ofMinutes(120)));
		at(START.minus(Duration.ofMinutes(5)));
		assertThat(view().allowedActions()).containsExactlyInAnyOrder(VisitAction.CHECK_IN);
		checkIn(this.occurrence, code(this.occurrence));
		assertThat(view().allowedActions()).containsExactly(VisitAction.START);
		ProviderVisitView started = inMarket(() -> this.providerVisits.start(this.leadAccount, this.occurrence, null,
				key(), path(this.occurrence)));
		assertThat(started.occurrenceStatus()).isEqualTo(OccurrenceStatus.IN_PROGRESS);
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.complete(this.leadAccount, this.occurrence,
				List.of(UuidV7.next()), null, null, key(), path(this.occurrence))))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		at(START.plus(LENGTH));
		ProviderVisitView completed = inMarket(() -> this.providerVisits.complete(this.leadAccount, this.occurrence,
				List.of(), "Kitchen and two rooms done", null, key(), path(this.occurrence)));
		assertThat(completed.occurrenceStatus()).isEqualTo(OccurrenceStatus.COMPLETED);
		assertThat(completed.completedAt()).isEqualTo(START.plus(LENGTH));
		assertThat(completed.allowedActions()).isEmpty();
		StaffVisitView staff = inMarket(() -> this.staffVisits.get(this.occurrence));
		assertThat(staff.completion()).isNotNull();
		assertThat(staff.completion().noteForCustomer()).isEqualTo("Kitchen and two rooms done");
		// A helper sees the visit, with no actions.
		ProviderVisitView helper = inMarket(() -> this.providerVisits.get(this.helperAccount, this.occurrence));
		assertThat(helper.allowedActions()).isEmpty();
		assertThatThrownBy(() -> inMarket(() -> this.providerVisits.start(this.helperAccount, this.occurrence, null,
				key(), path(this.occurrence))))
			.isInstanceOf(NotVisitLeadException.class);
	}

	@Test
	void aRetryWithTheSameKeyGetsTheFirstAnswer() {
		at(START.minus(Duration.ofMinutes(30)));
		String departKey = key();
		inMarket(() -> this.providerVisits.depart(this.leadAccount, this.occurrence, null, departKey,
				path(this.occurrence)));
		ProviderVisitView again = inMarket(() -> this.providerVisits.depart(this.leadAccount, this.occurrence, null,
				departKey, path(this.occurrence)));
		assertThat(again.occurrenceStatus()).isEqualTo(OccurrenceStatus.EN_ROUTE);

		String code = code(this.occurrence);
		String wrongKey = key();
		assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code), wrongKey))
			.isInstanceOf(CheckInCodeInvalidException.class);
		assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code), wrongKey))
			.isInstanceOfSatisfying(FulfilmentRefusalReplayException.class,
					replayed -> assertThat(replayed.getStatusCode().value()).isEqualTo(422));
		assertThat(wrongAttempts(this.occurrence)).isEqualTo(1);
		assertThatThrownBy(() -> checkIn(this.occurrence, code, wrongKey))
			.isInstanceOf(FulfilmentIdempotencyKeyReusedException.class);
	}

	// ---- Staff ----

	@Test
	void staffRecordTheStepsOperationsConfirmed() {
		at(START.minus(Duration.ofMinutes(10)));
		StaffVisitView before = inMarket(() -> this.staffVisits.get(this.occurrence));
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.recordCheckIn(this.occurrence,
				before.lockVersion() + 1, START.minus(Duration.ofMinutes(15)), StaffConfirmationChannel.CALL_WITH_CUSTOMER,
				Set.of(), "Customer confirmed", STAFF_USER)))
			.isInstanceOf(OptimisticLockingFailureException.class);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.recordCheckIn(this.occurrence, before.lockVersion(),
				START.minus(Duration.ofMinutes(61)), StaffConfirmationChannel.CALL_WITH_CUSTOMER, Set.of(),
				"Customer confirmed", STAFF_USER)))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		StaffVisitView arrived = inMarket(() -> this.staffVisits.recordCheckIn(this.occurrence, before.lockVersion(),
				START.minus(Duration.ofMinutes(15)), StaffConfirmationChannel.CALL_WITH_CUSTOMER,
				Set.of(this.team.helperAssignmentIds().getFirst()), "Customer confirmed", STAFF_USER));
		assertThat(arrived.occurrenceStatus()).isEqualTo(OccurrenceStatus.ARRIVED);
		assertThat(arrived.checkIn().method()).isEqualTo(CheckInMethod.OPERATIONS);
		assertThat(arrived.checkIn().recordedByStaffId()).isEqualTo(STAFF_USER);
		assertThat(arrived.lockVersion()).isGreaterThan(before.lockVersion());

		StaffVisitView started = inMarket(() -> this.staffVisits.recordProgress(this.occurrence, arrived.lockVersion(),
				StaffProgressEvent.START, START.minus(Duration.ofMinutes(12)), "Provider called", STAFF_USER));
		assertThat(started.occurrenceStatus()).isEqualTo(OccurrenceStatus.IN_PROGRESS);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.recordProgress(this.occurrence, started.lockVersion(),
				StaffProgressEvent.COMPLETE, START.minus(Duration.ofMinutes(13)), "Before the start", STAFF_USER)))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		StaffVisitView completed = inMarket(() -> this.staffVisits.recordProgress(this.occurrence,
				started.lockVersion(), StaffProgressEvent.COMPLETE, START.minus(Duration.ofMinutes(11)), "Done",
				STAFF_USER));
		assertThat(completed.occurrenceStatus()).isEqualTo(OccurrenceStatus.COMPLETED);
		assertThat(completed.completion().recordedByStaffId()).isEqualTo(STAFF_USER);
	}

	@Test
	void staffMarkANoShowOnlyOnceTheAlertTimeHasPassed() {
		at(START.minus(Duration.ofMinutes(120)));
		long departed = inMarket(() -> this.staffVisits.recordProgress(this.occurrence,
				inMarket(() -> this.staffVisits.get(this.occurrence)).lockVersion(), StaffProgressEvent.DEPART,
				START.minus(Duration.ofMinutes(125)), "Provider called", STAFF_USER))
			.lockVersion();
		StaffVisitView undone = inMarket(() -> this.staffVisits.recordProgress(this.occurrence, departed,
				StaffProgressEvent.UNDO_DEPART, START.minus(Duration.ofMinutes(121)), "Wrong visit", STAFF_USER));
		assertThat(undone.occurrenceStatus()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		at(START.plus(Duration.ofMinutes(14)));
		assertThatThrownBy(() -> inMarket(
				() -> this.staffVisits.markMissed(this.occurrence, undone.lockVersion(), "No show", STAFF_USER)))
			.isInstanceOf(CheckInWindowException.class);
		at(START.plus(Duration.ofMinutes(16)));
		await().atMost(Duration.ofSeconds(30)).until(() -> alerts(this.occurrence).containsKey("LATE_CHECK_IN"));
		StaffVisitView missed = inMarket(
				() -> this.staffVisits.markMissed(this.occurrence, undone.lockVersion(), "No show", STAFF_USER));
		assertThat(missed.occurrenceStatus()).isEqualTo(OccurrenceStatus.MISSED);
		assertThat(outcome(this.occurrence, "LATE_CHECK_IN")).isEqualTo("MARKED_MISSED");
	}

	@Test
	void staffWritesOnAnOccurrenceWithoutAVisitRecordAreNotFound() {
		UUID unconfirmed = visitFor(this.customer, this.customer, null);
		at(START.plus(Duration.ofMinutes(20)));
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.markMissed(unconfirmed, 0, "No show", STAFF_USER)))
			.isInstanceOf(VisitNotFoundException.class);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.recordProgress(unconfirmed, 0, StaffProgressEvent.DEPART,
				START, "Provider called", STAFF_USER)))
			.isInstanceOf(VisitNotFoundException.class);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.recordCheckIn(unconfirmed, 0, START,
				StaffConfirmationChannel.CALL_WITH_CUSTOMER, Set.of(), "Customer confirmed", STAFF_USER)))
			.isInstanceOf(VisitNotFoundException.class);
		assertThatThrownBy(() -> inMarket(
				() -> this.staffVisits.decideCheckIn(unconfirmed, 0, true, "Customer confirmed", STAFF_USER)))
			.isInstanceOf(VisitNotFoundException.class);
	}

	@Test
	void staffAcknowledgeAndResolveAlerts() {
		at(START.minus(Duration.ofMinutes(30)));
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThatThrownBy(() -> checkIn(this.occurrence, wrong(code(this.occurrence))))
				.isInstanceOf(CheckInCodeInvalidException.class);
		}
		VisitAlertView alert = inMarket(() -> this.staffVisits.get(this.occurrence)).alerts().getFirst();
		assertThat(alert.kind()).isEqualTo(VisitAlertKind.CHECK_IN_CODE_LOCKED);
		VisitAlertView taken = inMarket(() -> this.staffVisits.acknowledgeAlert(alert.id(), alert.lockVersion(), STAFF_USER));
		assertThat(taken.status()).isEqualTo(VisitAlertStatus.ACKNOWLEDGED);
		assertThat(taken.acknowledgedByStaffId()).isEqualTo(STAFF_USER);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.resolveAlert(alert.id(), taken.lockVersion(),
				VisitAlertOutcome.REPLACEMENT_ARRANGED, null, true, false, STAFF_USER)))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.resolveAlert(alert.id(), taken.lockVersion(),
				VisitAlertOutcome.OTHER, " ", true, false, STAFF_USER)))
			.isInstanceOf(InvalidFulfilmentInputException.class);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.resolveAlert(alert.id(), taken.lockVersion(),
				VisitAlertOutcome.CUSTOMER_CONTACTED, null, false, true, STAFF_USER)))
			.isInstanceOf(AccessNotPermittedException.class);
		VisitAlertView resolved = inMarket(() -> this.staffVisits.resolveAlert(alert.id(), taken.lockVersion(),
				VisitAlertOutcome.CUSTOMER_CONTACTED, "Customer will show the code", true, false, STAFF_USER));
		assertThat(resolved.status()).isEqualTo(VisitAlertStatus.RESOLVED);
		assertThat(resolved.resolvedByStaffId()).isEqualTo(STAFF_USER);
		assertThatThrownBy(() -> inMarket(() -> this.staffVisits.resolveAlert(alert.id(), resolved.lockVersion(),
				VisitAlertOutcome.CUSTOMER_CONTACTED, null, true, false, STAFF_USER)))
			.isInstanceOf(FulfilmentStateConflictException.class);
	}

	// ---- The visit record follows the occurrence ----

	@Test
	void theVisitOpensWhenAProviderIsConfirmedAndClosesWithTheOccurrence() {
		UUID opened = visit();
		this.data.team(opened, this.team.leadProviderId());
		this.data.status(opened, OccurrenceStatus.PROVIDER_CONFIRMED);
		UUID agreement = inMarket(() -> this.agreements.occurrence(opened)).agreementId();
		publish(new OccurrenceStatusChanged(UuidV7.next(), ETHIOPIA, agreement, opened, OccurrenceStatus.SCHEDULED,
				OccurrenceStatus.PROVIDER_CONFIRMED, null));
		await().atMost(Duration.ofSeconds(30)).until(() -> visitExists(opened));
		assertThat(lateTimer(opened).status()).isEqualTo(TimerStatus.SCHEDULED);

		at(START.minus(Duration.ofMinutes(30)));
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThatThrownBy(() -> checkIn(opened, wrong(code(opened)))).isInstanceOf(CheckInCodeInvalidException.class);
		}
		this.data.status(opened, OccurrenceStatus.CANCELLED);
		publish(new OccurrenceStatusChanged(UuidV7.next(), ETHIOPIA, agreement, opened,
				OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.CANCELLED, null));
		await().atMost(Duration.ofSeconds(30)).until(() -> "RESOLVED".equals(alerts(opened).get("CHECK_IN_CODE_LOCKED")));
		assertThat(outcome(opened, "CHECK_IN_CODE_LOCKED")).isEqualTo("OCCURRENCE_CLOSED");
		assertThat(lateTimer(opened).status()).isEqualTo(TimerStatus.CANCELLED);
	}

	// ---- Helpers ----

	private UUID visit() {
		return visitFor(this.customer, this.customer, null);
	}

	/** A visit of the common lead whose booking request names this recipient (stored JSON). */
	private UUID visitWithRequestRecipient(UUID payer, String recipient) {
		Instant now = this.clock.instant();
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		UUID occurrence = this.data.occurrence(payer, payer, recipient, START, LENGTH);
		this.data.team(occurrence, this.team.leadProviderId());
		this.data.confirm(occurrence);
		this.clock.fixAt(now);
		return occurrence;
	}

	private UUID visitFor(UUID payer, UUID recipient, @Nullable UUID lead) {
		Instant now = this.clock.instant();
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		UUID occurrence = this.data.occurrence(payer, recipient, START, LENGTH);
		if (lead != null) {
			this.data.team(occurrence, lead);
			this.data.confirm(occurrence);
		}
		this.clock.fixAt(now);
		return occurrence;
	}

	private void at(Instant instant) {
		this.clock.fixAt(instant);
	}

	private <T> T inMarket(Supplier<T> action) {
		return MarketScope.call(ETHIOPIA, action::get);
	}

	private void publish(Object event) {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(tx -> this.events.publishEvent(event)));
	}

	private ProviderVisitView view() {
		return inMarket(() -> this.providerVisits.get(this.leadAccount, this.occurrence));
	}

	private String code(UUID occurrence) {
		UUID recipient = inMarket(() -> this.agreements.get(this.agreements.occurrence(occurrence).agreementId()))
			.recipientCustomerId();
		return inMarket(() -> this.customerVisits.checkInCode(recipient, occurrence)).code();
	}

	private static String wrong(String code) {
		return String.format("%04d", (Integer.parseInt(code) + 1) % 10_000);
	}

	private static String key() {
		return UUID.randomUUID().toString();
	}

	private static String path(UUID occurrence) {
		return "/api/v1/provider/visits/" + occurrence + "/check-in";
	}

	private static ProviderCheckIn codeCheckIn(String code, Set<UUID> helpers) {
		return new ProviderCheckIn(CheckInMethod.CODE, code, null, null, helpers, null);
	}

	private ProviderVisitView checkIn(UUID occurrence, String code) {
		return checkIn(occurrence, code, key());
	}

	private ProviderVisitView checkIn(UUID occurrence, String code, String key) {
		UUID account = leadAccountOf(occurrence);
		return inMarket(
				() -> this.providerVisits.checkIn(account, occurrence, codeCheckIn(code, Set.of()), key, path(occurrence)));
	}

	private ProviderVisitView gpsCheckIn(UUID occurrence, String key) {
		Instant now = this.clock.instant();
		ProviderCheckIn gps = new ProviderCheckIn(CheckInMethod.GPS, null,
				new ProviderCheckIn.GpsFix(8.99512345, 38.80087654, 12.4, now.minusSeconds(60)),
				GpsFallbackReason.CUSTOMER_NOT_PRESENT, Set.of(), null);
		return inMarket(() -> this.providerVisits.checkIn(this.leadAccount, occurrence, gps, key, path(occurrence)));
	}

	/** Every occurrence of these tests has the same lead. */
	private UUID leadAccountOf(UUID occurrence) {
		return this.leadAccount;
	}

	private int wrongAttempts(UUID occurrence) {
		return this.data.jdbc()
			.sql("SELECT wrong_code_attempts FROM fulfilment_visits WHERE occurrence_id = :id")
			.param("id", occurrence)
			.query(Integer.class)
			.single();
	}

	private boolean visitExists(UUID occurrence) {
		return this.data.jdbc()
			.sql("SELECT count(*) FROM fulfilment_visits WHERE occurrence_id = :id")
			.param("id", occurrence)
			.query(Long.class)
			.single() > 0;
	}

	/** Each alert kind of the visit with its status. */
	private Map<String, String> alerts(UUID occurrence) {
		Map<String, String> alerts = new HashMap<>();
		this.data.jdbc()
			.sql("SELECT kind, status FROM fulfilment_visit_alerts WHERE occurrence_id = :id")
			.param("id", occurrence)
			.query((rs, row) -> Map.entry(rs.getString("kind"), rs.getString("status")))
			.list()
			.forEach(entry -> alerts.put(entry.getKey(), entry.getValue()));
		return alerts;
	}

	private String outcome(UUID occurrence, String kind) {
		return this.data.jdbc()
			.sql("SELECT outcome FROM fulfilment_visit_alerts WHERE occurrence_id = :id AND kind = :kind")
			.param("id", occurrence)
			.param("kind", kind)
			.query(String.class)
			.single();
	}

	private Timer lateTimer(UUID occurrence) {
		Optional<Timer> late = inMarket(() -> this.timers.findByTarget(TimerTarget.of(FulfilmentRecords.VISIT, occurrence)))
			.stream()
			.filter(timer -> timer.action().equals(VisitRecords.LATE_CHECK_IN_ACTION))
			.findFirst();
		return late.orElseThrow();
	}

}
