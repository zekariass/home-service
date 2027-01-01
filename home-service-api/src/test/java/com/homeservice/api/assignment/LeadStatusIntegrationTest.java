package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.ProviderStatusChanged;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceVisitDay;
import com.homeservice.api.scheduling.agreement.VisitDayEvent;
import com.homeservice.api.scheduling.agreement.VisitDayFacts;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.time.TestClock;

/**
 * The occurrence follows its ACCEPTED lead (Plan P1.C1, part C1b-2c; assignment.yaml STATUS DOMAINS,
 * PROVIDER WITHDRAWAL, OCCURRENCE CHANGES): confirm-provider, release-lead and replace-lead through
 * scheduling's entry point, the late check-in alert after a release, the re-check when a departure
 * is undone, and late withdrawals (register C0-C Q13): flagged, counted, escalated and published.
 */
@IntegrationTest
@RecordApplicationEvents
class LeadStatusIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa: 25 hours before the visit. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** Tuesday 3 May 2033, 10:00 to 12:00 in Addis Ababa (07:00 to 09:00 UTC). */
	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 3);

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	/** The illustrative {@code late-withdrawal-before} of the test market: 24 hours. */
	static final Instant LATE_FROM = STARTS.minus(Duration.ofHours(24));

	static final String PATH = "/api/v1/provider/job-offers/test/acceptance";

	static final Duration LISTENERS = Duration.ofSeconds(30);

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	ProviderJobService jobs;

	@Autowired
	StaffingService staffing;

	@Autowired
	ProviderReliability reliability;

	@Autowired
	AgreementService agreements;

	@Autowired
	OccurrenceVisitDay visitDay;

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	ApplicationEvents events;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@Autowired
	TransactionTemplate transactions;

	StaffingTestData data;

	UUID staff;

	UUID provider;

	UUID account;

	UUID occurrence;

	/** The records the listeners' publications name, to wait for them. */
	final List<UUID> watched = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.staff = UuidV7.next();
		this.provider = this.data.cleaner("Abebe", 0, NOW);
		this.account = link(this.provider);
		this.occurrence = this.data.occurrence(VISIT_DAY, LocalTime.of(10, 0), Duration.ofHours(2));
		this.watched.add(this.provider);
		this.watched.add(this.occurrence);
	}

	@AfterEach
	void tearDown() {
		ListenerCompletion.thenCleanUp(this::awaitListeners, () -> {
			this.data.deleteAll();
			this.clock.useSystemTime();
		});
	}

	// ---- confirm-provider ----

	@Test
	void aRecordedLeadAcceptanceConfirmsTheOccurrenceAndFulfilmentOpensTheVisit() {
		recordAccepted(this.provider);

		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		StatusHistoryEntry confirmed = history().getLast();
		assertThat(confirmed.previousStatus()).isEqualTo("SCHEDULED");
		assertThat(confirmed.event()).isEqualTo("CONFIRM_PROVIDER");
		assertThat(confirmed.actor().type()).isEqualTo(ActorType.STAFF);
		awaitListeners();
		assertThat(visits()).isEqualTo(1);
		assertThat(lateCheckInTimer()).isEqualTo("SCHEDULED");
	}

	@Test
	void aProvidersAcceptanceOfTheLeadOfferConfirmsTheOccurrence() {
		AssignmentView offered = create(AssignmentMode.OFFER, this.provider, null);
		assertThat(status()).isEqualTo(OccurrenceStatus.SCHEDULED);

		inMarket(() -> this.jobs.accept(this.account, offered.id(), null, "test-key-" + UuidV7.next(), PATH));

		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(history().getLast().actor().type()).isEqualTo(ActorType.PROVIDER);
	}

	@Test
	void aHelperChangesNoOccurrenceStatus() {
		UUID helperSlot = helperSlot();
		UUID helper = this.data.cleaner("Helper", 300, NOW);

		AssignmentView accepted = createIn(helperSlot, AssignmentMode.RECORD_ACCEPTANCE, helper,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW));
		assertThat(status()).isEqualTo(OccurrenceStatus.SCHEDULED);

		recordAccepted(this.provider);
		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		release(get(accepted.id()), StaffEndReasonCode.STAFFING_CHANGED);
		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(history().getLast().event()).isEqualTo("CONFIRM_PROVIDER");
	}

	// ---- release-lead ----

	@Test
	void aLeadsWithdrawalPutsTheOccurrenceBackAndTheLateCheckInTimerRaisesNoAlert() {
		AssignmentView accepted = recordAccepted(this.provider);
		awaitListeners();
		assertThat(lateCheckInTimer()).isEqualTo("SCHEDULED");

		withdraw(accepted.id());

		assertThat(status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		StatusHistoryEntry released = history().getLast();
		assertThat(released.previousStatus()).isEqualTo("PROVIDER_CONFIRMED");
		assertThat(released.event()).isEqualTo("RELEASE_LEAD");
		assertThat(released.actor().type()).isEqualTo(ActorType.PROVIDER);
		assertThat(released.reason()).isEqualTo(AssignmentEndReason.PROVIDER_WITHDREW.name());
		awaitListeners();

		// Fifteen minutes after the start, with nobody assigned: no "provider is late" alert.
		this.clock.fixAt(STARTS.plus(Duration.ofMinutes(15)));
		await().atMost(LISTENERS).until(() -> lateCheckInTimer().equals("FIRED"));
		assertThat(alerts()).isZero();
	}

	@Test
	void aStaffReleaseOfTheLeadEnRoutePutsTheOccurrenceBackToScheduled() {
		AssignmentView accepted = recordAccepted(this.provider);
		visitDay(VisitDayEvent.DEPART, Actor.provider(this.account.toString()));
		assertThat(status()).isEqualTo(OccurrenceStatus.EN_ROUTE);

		release(get(accepted.id()), StaffEndReasonCode.PROVIDER_UNREACHABLE);

		assertThat(status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		StatusHistoryEntry released = history().getLast();
		assertThat(released.previousStatus()).isEqualTo("EN_ROUTE");
		assertThat(released.event()).isEqualTo("RELEASE_LEAD");
		assertThat(released.actor().type()).isEqualTo(ActorType.STAFF);
	}

	// ---- replace-lead ----

	@Test
	void anAcceptedReplacementOfTheLeadKeepsTheOccurrenceConfirmed() {
		AssignmentView accepted = recordAccepted(this.provider);
		UUID other = this.data.cleaner("Other", 300, NOW);

		replace(accepted, other);

		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		StatusHistoryEntry replaced = history().getLast();
		assertThat(replaced.previousStatus()).isEqualTo("PROVIDER_CONFIRMED");
		assertThat(replaced.newStatus()).isEqualTo("PROVIDER_CONFIRMED");
		assertThat(replaced.event()).isEqualTo("REPLACE_LEAD");
	}

	@Test
	void aReplacementOfTheLeadEnRouteTakesTheOccurrenceBackToProviderConfirmed() {
		AssignmentView accepted = recordAccepted(this.provider);
		visitDay(VisitDayEvent.DEPART, Actor.provider(this.account.toString()));
		UUID other = this.data.cleaner("Other", 300, NOW);

		replace(accepted, other);

		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(history().getLast().previousStatus()).isEqualTo("EN_ROUTE");
		assertThat(history().getLast().event()).isEqualTo("REPLACE_LEAD");
	}

	@Test
	void aReplacementWhoseLeadWithdrewMeanwhileConfirmsTheOccurrenceAgain() {
		AssignmentView accepted = recordAccepted(this.provider);
		UUID other = this.data.cleaner("Other", 300, NOW);
		UUID otherAccount = link(other);
		AssignmentView replacement = replaceWith(accepted, other, AssignmentMode.OFFER, null);
		withdraw(accepted.id());
		assertThat(status()).isEqualTo(OccurrenceStatus.SCHEDULED);

		inMarket(() -> this.jobs.accept(otherAccount, replacement.id(), null, "test-key-" + UuidV7.next(), PATH));

		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(history().getLast().event()).isEqualTo("CONFIRM_PROVIDER");
	}

	// ---- The re-check when a departure is undone ----

	@Test
	void anOffboardedLeadIsReleasedWhenTheirDepartureIsUndone() {
		AssignmentView accepted = recordAccepted(this.provider);
		visitDay(VisitDayEvent.DEPART, Actor.provider(this.account.toString()));
		providerStatus(ProviderStatus.ACTIVE, ProviderStatus.OFFBOARDED);
		awaitListeners();
		// En route, the reaction leaves the visit its provider.
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);

		visitDay(VisitDayEvent.UNDO_DEPART, StaffingTestData.STAFF);
		awaitListeners();

		AssignmentView released = get(accepted.id());
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_OFFBOARDED);
		assertThat(status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		StatusHistoryEntry releasedLead = history().getLast();
		assertThat(releasedLead.event()).isEqualTo("RELEASE_LEAD");
		assertThat(releasedLead.actor().type()).isEqualTo(ActorType.SYSTEM);
		assertThat(this.data.assignedLock(this.occurrence)).isFalse();
	}

	@Test
	void anEligibleLeadKeepsTheJobWhenTheirDepartureIsUndone() {
		AssignmentView accepted = recordAccepted(this.provider);
		visitDay(VisitDayEvent.DEPART, Actor.provider(this.account.toString()));

		visitDay(VisitDayEvent.UNDO_DEPART, StaffingTestData.STAFF);
		awaitListeners();

		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
	}

	// ---- Late withdrawals (Q13) ----

	@Test
	void aWithdrawalWithinTheWindowIsLateCountedEscalatedAndPublished() {
		AssignmentView accepted = recordAccepted(this.provider);
		this.clock.fixAt(LATE_FROM);

		withdraw(accepted.id());

		AssignmentView withdrew = get(accepted.id());
		assertThat(withdrew.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(withdrew.ended().lateWithdrawal()).isTrue();
		assertThat(lateWithdrawals(this.provider)).isEqualTo(1);
		StaffingView record = inMarket(() -> this.staffing.get(this.occurrence));
		assertThat(record.escalatedAt()).isEqualTo(LATE_FROM);
		assertThat(record.escalated()).isTrue();
		assertThat(this.events.stream(ProviderWithdrewLate.class)).singleElement().satisfies(late -> {
			assertThat(late.marketId()).isEqualTo(ETHIOPIA);
			assertThat(late.providerId()).isEqualTo(this.provider);
			assertThat(late.assignmentId()).isEqualTo(accepted.id());
			assertThat(late.occurrenceId()).isEqualTo(this.occurrence);
		});
		assertThat(this.events.stream(OccurrenceStaffingEscalated.class)).singleElement()
			.satisfies(escalated -> assertThat(escalated.occurrenceId()).isEqualTo(this.occurrence));
	}

	@Test
	void aWithdrawalJustBeforeTheWindowIsNotLate() {
		AssignmentView accepted = recordAccepted(this.provider);
		this.clock.fixAt(LATE_FROM.minusSeconds(1));

		withdraw(accepted.id());

		assertThat(get(accepted.id()).ended().lateWithdrawal()).isFalse();
		assertThat(lateWithdrawals(this.provider)).isZero();
		StaffingView record = inMarket(() -> this.staffing.get(this.occurrence));
		assertThat(record.escalatedAt()).isNull();
		assertThat(record.escalated()).isFalse();
		assertThat(this.events.stream(ProviderWithdrewLate.class)).isEmpty();
		assertThat(this.events.stream(OccurrenceStaffingEscalated.class)).isEmpty();
	}

	@Test
	void aStaffReleaseBecauseTheProviderCannotAttendIsALateWithdrawalWithinTheWindow() {
		AssignmentView accepted = recordAccepted(this.provider);
		this.clock.fixAt(STARTS.minus(Duration.ofHours(2)));

		release(get(accepted.id()), StaffEndReasonCode.PROVIDER_CANNOT_ATTEND);

		assertThat(get(accepted.id()).ended().lateWithdrawal()).isTrue();
		assertThat(lateWithdrawals(this.provider)).isEqualTo(1);
		assertThat(inMarket(() -> this.staffing.get(this.occurrence)).escalated()).isTrue();
		assertThat(this.events.stream(ProviderWithdrewLate.class)).hasSize(1);
	}

	@Test
	void aStaffReleaseForAnotherReasonIsNoLateWithdrawal() {
		AssignmentView accepted = recordAccepted(this.provider);
		this.clock.fixAt(STARTS.minus(Duration.ofHours(2)));

		release(get(accepted.id()), StaffEndReasonCode.STAFFING_CHANGED);

		assertThat(get(accepted.id()).ended().lateWithdrawal()).isFalse();
		assertThat(lateWithdrawals(this.provider)).isZero();
		assertThat(inMarket(() -> this.staffing.get(this.occurrence)).escalatedAt()).isNull();
	}

	@Test
	void theEscalationClearsWhenTheSlotIsFilledAgainAndKeepsItsFirstTime() {
		AssignmentView accepted = recordAccepted(this.provider);
		this.clock.fixAt(LATE_FROM);
		withdraw(accepted.id());
		this.clock.fixAt(LATE_FROM.plus(Duration.ofMinutes(10)));

		AssignmentView other = recordAccepted(this.data.cleaner("Other", 300, NOW));

		StaffingView record = inMarket(() -> this.staffing.get(this.occurrence));
		assertThat(record.escalated()).isFalse();
		assertThat(record.escalatedAt()).isEqualTo(LATE_FROM);

		// A second late withdrawal escalates it again, and the first time stays.
		this.clock.fixAt(LATE_FROM.plus(Duration.ofMinutes(20)));
		release(get(other.id()), StaffEndReasonCode.PROVIDER_CANNOT_ATTEND);
		StaffingView again = inMarket(() -> this.staffing.get(this.occurrence));
		assertThat(again.escalated()).isTrue();
		assertThat(again.escalatedAt()).isEqualTo(LATE_FROM);
		assertThat(this.events.stream(OccurrenceStaffingEscalated.class)).hasSize(2);
	}

	@Test
	void theReliabilityRecordIsTheMarketsCountOfTheProvidersLateWithdrawals() {
		AssignmentView first = recordAccepted(this.provider);
		UUID secondVisit = this.data.occurrence(VISIT_DAY, LocalTime.of(15, 0), Duration.ofHours(2));
		this.watched.add(secondVisit);
		AssignmentView second = createOn(secondVisit, this.provider);
		this.clock.fixAt(STARTS.minus(Duration.ofHours(2)));

		withdraw(first.id());
		withdraw(second.id());

		assertThat(lateWithdrawals(this.provider)).isEqualTo(2);
		assertThat(lateWithdrawals(UuidV7.next())).isZero();
		assertThatExceptionOfType(com.homeservice.api.shared.market.MarketScopeRequiredException.class)
			.isThrownBy(() -> this.reliability.lateWithdrawals(this.provider));
	}

	// ---- Helpers ----

	private OccurrenceStatus status() {
		return inMarket(() -> this.agreements.occurrence(this.occurrence)).status();
	}

	private List<StatusHistoryEntry> history() {
		return inMarket(() -> this.agreements.occurrenceHistory(this.occurrence));
	}

	private long lateWithdrawals(UUID providerId) {
		return inMarket(() -> this.reliability.lateWithdrawals(providerId));
	}

	/** A visit-day row as fulfilment applies it, with its facts holding. */
	private void visitDay(VisitDayEvent event, Actor actor) {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.visitDay
			.apply(this.occurrence, event, actor, new VisitDayFacts(true, true), "test-suite", null)));
	}

	private long visits() {
		return this.jdbc.sql("SELECT count(*) FROM fulfilment_visits WHERE occurrence_id = :id")
			.param("id", this.occurrence)
			.query(Long.class)
			.single();
	}

	private long alerts() {
		return this.jdbc.sql("SELECT count(*) FROM fulfilment_visit_alerts WHERE occurrence_id = :id")
			.param("id", this.occurrence)
			.query(Long.class)
			.single();
	}

	private String lateCheckInTimer() {
		return this.jdbc.sql("SELECT status FROM shared_timer WHERE target_id = :id AND action = 'fulfilment.late-check-in'")
			.param("id", this.occurrence)
			.query(String.class)
			.single();
	}

	/**
	 * Changes the provider's status as the provider module does, with its event (the test provider
	 * is inserted without the provider module's history).
	 */
	private void providerStatus(ProviderStatus from, ProviderStatus to) {
		this.jdbc.sql("UPDATE providers SET status = :status WHERE id = :id")
			.param("status", to.name())
			.param("id", this.provider)
			.update();
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(
				status -> this.publisher.publishEvent(new ProviderStatusChanged(UuidV7.next(), ETHIOPIA, this.provider,
						from, to))));
	}

	private void awaitListeners() {
		ListenerCompletion.awaitFinished(this.jdbc, LISTENERS, () -> this.watched, () -> true);
	}

	/** Links the provider record to a fresh fake account ID, as the provider's sign-in would. */
	private UUID link(UUID providerId) {
		UUID accountId = UuidV7.next();
		this.jdbc.sql("UPDATE providers SET account_id = :account WHERE id = :id")
			.param("account", accountId)
			.param("id", providerId)
			.update();
		return accountId;
	}

	/** Adds one HELPER slot to the occurrence's LEAD, and returns its ID. */
	private UUID helperSlot() {
		long lockVersion = inMarket(() -> this.staffing.get(this.occurrence)).lockVersion();
		StaffingView team = inMarket(() -> this.staffing.replaceSlots(this.occurrence,
				new StaffingSlotsChange(lockVersion,
						List.of(new StaffingSlotsChange.Slot(this.occurrence, AssignmentRole.LEAD, null),
								new StaffingSlotsChange.Slot(null, AssignmentRole.HELPER, null))),
				this.staff));
		return team.slots().stream().filter(slot -> slot.role() == AssignmentRole.HELPER).findFirst().orElseThrow()
			.slotId();
	}

	private AssignmentView recordAccepted(UUID providerId) {
		return create(AssignmentMode.RECORD_ACCEPTANCE, providerId,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, this.clock.instant()));
	}

	private AssignmentView create(AssignmentMode mode, UUID providerId,
			NewAssignment.@Nullable RecordedAcceptance response) {
		long lockVersion = inMarket(() -> this.staffing.get(this.occurrence)).lockVersion();
		return inMarket(() -> this.assignments.create(new NewAssignment(this.occurrence, lockVersion, this.occurrence,
				providerId, mode, null, null, false, response), this.staff, "test-key-" + UuidV7.next(),
				"/api/v1/admin/occurrence-staffing/test/assignments"));
	}

	/** A create for a slot of the occurrence, with an override in case the provider needs one. */
	private AssignmentView createIn(UUID slotId, AssignmentMode mode, UUID providerId,
			NewAssignment.@Nullable RecordedAcceptance response) {
		long lockVersion = inMarket(() -> this.staffing.get(this.occurrence)).lockVersion();
		return inMarket(() -> this.assignments.create(new NewAssignment(this.occurrence, lockVersion, slotId,
				providerId, mode, new NewAssignment.OverrideInput(OverrideReasonCode.RECOMMENDED_UNREACHABLE, null),
				null, false, response), this.staff, "test-key-" + UuidV7.next(),
				"/api/v1/admin/occurrence-staffing/test/assignments"));
	}

	/** A recorded acceptance of the LEAD of another occurrence. */
	private AssignmentView createOn(UUID occurrenceId, UUID providerId) {
		long lockVersion = inMarket(() -> this.staffing.get(occurrenceId)).lockVersion();
		return inMarket(() -> this.assignments.create(new NewAssignment(occurrenceId, lockVersion, occurrenceId,
				providerId, AssignmentMode.RECORD_ACCEPTANCE, null, null, false,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW)), this.staff,
				"test-key-" + UuidV7.next(), "/api/v1/admin/occurrence-staffing/test/assignments"));
	}

	private AssignmentView replace(AssignmentView replaced, UUID providerId) {
		return replaceWith(replaced, providerId, AssignmentMode.RECORD_ACCEPTANCE,
				new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, this.clock.instant()));
	}

	private AssignmentView replaceWith(AssignmentView replaced, UUID providerId, AssignmentMode mode,
			NewAssignment.@Nullable RecordedAcceptance response) {
		return inMarket(() -> this.assignments.replace(replaced.id(),
				new NewReplacement(replaced.lockVersion(), providerId, mode, null, null, false, response), this.staff,
				"test-key-" + UuidV7.next(), "/api/v1/admin/assignments/test/replacement"));
	}

	private void release(AssignmentView accepted, StaffEndReasonCode reason) {
		inMarket(() -> this.assignments.release(accepted.id(),
				new AssignmentEnding(accepted.lockVersion(), reason, null), this.staff));
	}

	private void withdraw(UUID assignmentId) {
		MarketScope.run(ETHIOPIA, () -> this.jobs.withdraw(this.account, assignmentId,
				JobWithdrawalReasonCode.UNABLE_TO_ATTEND, null, "test-key-" + UuidV7.next(),
				"/api/v1/provider/jobs/test/withdrawal"));
	}

	private AssignmentView get(UUID assignmentId) {
		return inMarket(() -> this.assignments.get(assignmentId));
	}

	private static <T> T inMarket(Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

}
