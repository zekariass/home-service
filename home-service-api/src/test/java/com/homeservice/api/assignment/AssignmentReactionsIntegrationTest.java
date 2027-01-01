package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.provider.ProviderCategoryDeactivated;
import com.homeservice.api.provider.ProviderEligibilityChanged;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.ProviderStatusChanged;
import com.homeservice.api.scheduling.agreement.AgreementEvent;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementStatusChanged;
import com.homeservice.api.scheduling.agreement.LockReason;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceStatusChanged;
import com.homeservice.api.scheduling.agreement.OccurrencesGenerated;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Assignment's reactions to the provider and scheduling modules' events (assignment.yaml COMMITTED
 * WORK WHEN THE PROVIDER OR THEIR TIME CHANGES, OCCURRENCE CHANGES; {@link AssignmentReactions}),
 * through the real events and listeners where the other module publishes them: pending work of a
 * provider who may no longer hold it is cancelled, accepted work stays and is flagged (released only
 * at offboarding), an ended occurrence ends its work, a retimed one cancels the pending work held for
 * the old times, and an ended agreement cancels its pending work. Every reaction decides on the
 * records as they are now, so a repeated or stale event changes nothing.
 */
@IntegrationTest
class AssignmentReactionsIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa: outside the illustrative quiet hours. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final LocalDate NOW_DAY = LocalDate.of(2033, 5, 2);

	static final LocalDate VISIT_DAY = LocalDate.of(2033, 5, 3);

	static final Actor STAFF = Actor.staff("01a2b000-0000-7000-8000-0000000c1b02");

	static final Duration LISTENERS = Duration.ofSeconds(30);

	@Autowired
	ApplicationContext context;

	@Autowired
	AssignmentService assignments;

	@Autowired
	AssignmentReactions reactions;

	@Autowired
	StaffingService staffing;

	@Autowired
	AgreementService agreements;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	StaffingTestData data;

	UUID staff;

	UUID provider;

	/** The records the listeners' publications name, to wait for them. */
	final List<UUID> watched = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new StaffingTestData(this.context);
		this.data.ensurePayBook(NOW);
		this.staff = UuidV7.next();
		this.provider = this.data.cleaner("Abebe", 0, NOW);
		this.watched.add(this.provider);
	}

	@AfterEach
	void tearDown() {
		ListenerCompletion.thenCleanUp(this::awaitListeners, () -> {
			this.data.deleteAll();
			this.clock.useSystemTime();
		});
	}

	// ---- Provider changes ----

	@Test
	void aSuspendedProviderLosesTheirPendingOfferAndKeepsTheirAcceptedJobFlagged() {
		UUID offeredOn = occurrence(VISIT_DAY);
		UUID acceptedOn = occurrence(VISIT_DAY.plusDays(1));
		AssignmentView offered = create(offeredOn, AssignmentMode.OFFER);
		AssignmentView accepted = create(acceptedOn, AssignmentMode.RECORD_ACCEPTANCE);

		providerStatus(ProviderStatus.ACTIVE, ProviderStatus.SUSPENDED);
		awaitListeners();

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_SUSPENDED);
		assertThat(holdStatus(offered.id())).isEqualTo("RELEASED");
		assertThat(timerStatus(offered.id(), AssignmentService.RESPONSE_ACTION)).isEqualTo("CANCELLED");
		assertThat(slot(offeredOn).status()).isEqualTo(StaffingSlotStatus.OPEN);
		assertThat(slot(offeredOn).attention()).containsExactly(StaffingAttention.PROVIDER_SUSPENDED);

		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(commitmentActive(accepted.id())).isTrue();
		assertThat(slot(acceptedOn).status()).isEqualTo(StaffingSlotStatus.FILLED);
		assertThat(slot(acceptedOn).attention()).containsExactly(StaffingAttention.PROVIDER_SUSPENDED);
		// The read for modules that need only the team (fulfilment) reads no standing.
		assertThat(MarketScope.call(ETHIOPIA, () -> this.staffing.getWithoutStandings(acceptedOn)).slots().getFirst()
			.attention()).isEmpty();
	}

	@Test
	void aLapsedCheckReportedByTheProviderModuleCancelsThePendingWork() {
		UUID offeredOn = occurrence(VISIT_DAY);
		UUID acceptedOn = occurrence(VISIT_DAY.plusDays(1));
		AssignmentView offered = create(offeredOn, AssignmentMode.OFFER);
		AssignmentView accepted = create(acceptedOn, AssignmentMode.RECORD_ACCEPTANCE);
		// The provider's checks lapsed yesterday; the provider module reports it with its event.
		this.jdbc.sql("UPDATE provider_stage_records SET valid_until = :day WHERE provider_id = :id")
			.param("day", Date.valueOf(NOW_DAY.minusDays(1)))
			.param("id", this.provider)
			.update();

		publish(new ProviderEligibilityChanged(UuidV7.next(), ETHIOPIA, this.provider));
		awaitListeners();

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_NOT_ELIGIBLE);
		assertThat(holdStatus(offered.id())).isEqualTo("RELEASED");
		assertThat(slot(offeredOn).attention()).containsExactly(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(slot(acceptedOn).attention()).containsExactly(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
	}

	@Test
	void pendingWorkOfAnAgreementWhoseServiceIsUnknownIsCancelledAsNotEligible() {
		UUID offeredOn = occurrence(VISIT_DAY);
		AssignmentView offered = create(offeredOn, AssignmentMode.OFFER);
		// As an agreement made before the job-details snapshot existed: the service is unknown, so the
		// provider's eligibility for it cannot be established (fail-closed). Scheduling's trigger keeps
		// the snapshot unchanged, so the test sets triggers aside for this one transaction.
		UUID agreement = agreementOf(offeredOn);
		this.transactions.executeWithoutResult(status -> {
			this.jdbc.sql("SET LOCAL session_replication_role = replica").update();
			this.jdbc.sql("""
					UPDATE agreements SET service_code = NULL, variant_code = NULL, risk_tier_code = NULL,
					    recipient_first_name = NULL, customer_notes = NULL, job_details_taken_at = NULL
					WHERE id = :id""").param("id", agreement).update();
		});

		MarketScope.run(ETHIOPIA, () -> this.reactions.providerChanged(this.provider));

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_NOT_ELIGIBLE);
	}

	@Test
	void anOffboardedProviderStillOnAJobIsShownNotEligible() {
		UUID acceptedOn = occurrence(VISIT_DAY);
		AssignmentView accepted = create(acceptedOn, AssignmentMode.RECORD_ACCEPTANCE);
		// Offboarded, before the reaction releases them (no event yet).
		this.jdbc.sql("UPDATE providers SET status = 'OFFBOARDED' WHERE id = :id").param("id", this.provider).update();

		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(slot(acceptedOn).status()).isEqualTo(StaffingSlotStatus.FILLED);
		assertThat(slot(acceptedOn).attention()).containsExactly(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
	}

	@Test
	void workOfAnEndedOccurrenceIsLeftForTheOccurrencesOwnReaction() {
		UUID offeredOn = occurrence(VISIT_DAY);
		AssignmentView offered = create(offeredOn, AssignmentMode.OFFER);
		this.data.occurrenceStatus(offeredOn, OccurrenceStatus.CANCELLED);
		this.jdbc.sql("UPDATE providers SET status = 'SUSPENDED' WHERE id = :id").param("id", this.provider).update();

		MarketScope.run(ETHIOPIA, () -> this.reactions.providerChanged(this.provider));
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);

		MarketScope.run(ETHIOPIA, () -> this.reactions.occurrencesChanged(List.of(offeredOn), List.of()));
		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(get(offered.id()).ended().reason()).isEqualTo(AssignmentEndReason.OCCURRENCE_ENDED);
	}

	@Test
	void aProviderNoLongerActivatedForTheCategoryLosesTheirPendingWork() {
		UUID offeredOn = occurrence(VISIT_DAY);
		UUID acceptedOn = occurrence(VISIT_DAY.plusDays(1));
		AssignmentView offered = create(offeredOn, AssignmentMode.IDENTIFY_CANDIDATE);
		AssignmentView accepted = create(acceptedOn, AssignmentMode.RECORD_ACCEPTANCE);
		this.jdbc.sql("""
				UPDATE provider_category_activations
				SET active = false, deactivated_at = :at, deactivated_by_type = 'STAFF'
				WHERE provider_id = :id""").param("at", Timestamp.from(NOW)).param("id", this.provider).update();

		publish(new ProviderCategoryDeactivated(UuidV7.next(), ETHIOPIA, this.provider, "cleaning"));
		awaitListeners();

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_NOT_ELIGIBLE);
		assertThat(holdStatus(offered.id())).isEqualTo("RELEASED");
		assertThat(slot(offeredOn).attention()).containsExactly(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(slot(acceptedOn).attention()).containsExactly(StaffingAttention.PROVIDER_NOT_ELIGIBLE);
	}

	@Test
	void anOffboardedProviderIsReleasedFromTheJobsThatHaveNotBegun() {
		UUID notBegun = occurrence(VISIT_DAY);
		UUID underWay = occurrence(VISIT_DAY.plusDays(1));
		AssignmentView waiting = create(notBegun, AssignmentMode.RECORD_ACCEPTANCE);
		AssignmentView going = create(underWay, AssignmentMode.RECORD_ACCEPTANCE);
		this.data.occurrenceStatus(underWay, OccurrenceStatus.EN_ROUTE);

		providerStatus(ProviderStatus.ACTIVE, ProviderStatus.OFFBOARDED);
		awaitListeners();

		AssignmentView released = get(waiting.id());
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.PROVIDER_OFFBOARDED);
		assertThat(commitmentActive(waiting.id())).isFalse();
		assertThat(this.data.assignedLock(notBegun)).isFalse();
		assertThat(slot(notBegun).status()).isEqualTo(StaffingSlotStatus.OPEN);
		assertThat(slot(notBegun).attention()).containsExactly(StaffingAttention.PROVIDER_WITHDREW);

		// A visit under way is never left without its provider by this reaction.
		assertThat(get(going.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(commitmentActive(going.id())).isTrue();
	}

	@Test
	void anEventAboutAnEligibleProviderChangesNothingHoweverOftenItComes() {
		UUID offeredOn = occurrence(VISIT_DAY);
		UUID acceptedOn = occurrence(VISIT_DAY.plusDays(1));
		AssignmentView offered = create(offeredOn, AssignmentMode.OFFER);
		AssignmentView accepted = create(acceptedOn, AssignmentMode.RECORD_ACCEPTANCE);

		for (int i = 0; i < 3; i++) {
			publish(new ProviderEligibilityChanged(UuidV7.next(), ETHIOPIA, this.provider));
		}
		awaitListeners();
		MarketScope.run(ETHIOPIA, () -> this.reactions.providerChanged(this.provider));

		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
		assertThat(get(offered.id()).lockVersion()).isEqualTo(offered.lockVersion());
		assertThat(get(accepted.id()).lockVersion()).isEqualTo(accepted.lockVersion());
		assertThat(slot(acceptedOn).attention()).isEmpty();
	}

	@Test
	void aRepeatedReCheckEndsTheWorkOnce() {
		UUID offeredOn = occurrence(VISIT_DAY);
		AssignmentView offered = create(offeredOn, AssignmentMode.OFFER);
		this.jdbc.sql("UPDATE providers SET status = 'SUSPENDED' WHERE id = :id").param("id", this.provider).update();

		MarketScope.run(ETHIOPIA, () -> this.reactions.providerChanged(this.provider));
		AssignmentView once = get(offered.id());
		MarketScope.run(ETHIOPIA, () -> this.reactions.providerChanged(this.provider));

		AssignmentView twice = get(offered.id());
		assertThat(twice.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(twice.lockVersion()).isEqualTo(once.lockVersion());
		assertThat(twice.history()).hasSameSizeAs(once.history());
	}

	// ---- Occurrence and agreement changes ----

	@Test
	void anEndedOccurrenceEndsItsPendingAndAcceptedWork() {
		UUID pendingOn = occurrence(VISIT_DAY);
		UUID acceptedOn = occurrence(VISIT_DAY.plusDays(1));
		AssignmentView offered = create(pendingOn, AssignmentMode.OFFER);
		AssignmentView accepted = create(acceptedOn, AssignmentMode.RECORD_ACCEPTANCE);
		this.data.occurrenceStatus(pendingOn, OccurrenceStatus.SKIPPED);
		this.data.occurrenceStatus(acceptedOn, OccurrenceStatus.CANCELLED);

		publish(new OccurrenceStatusChanged(UuidV7.next(), ETHIOPIA, agreementOf(pendingOn), pendingOn,
				OccurrenceStatus.SCHEDULED, OccurrenceStatus.SKIPPED, null));
		publish(new OccurrenceStatusChanged(UuidV7.next(), ETHIOPIA, agreementOf(acceptedOn), acceptedOn,
				OccurrenceStatus.SCHEDULED, OccurrenceStatus.CANCELLED, null));
		awaitListeners();

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.OCCURRENCE_ENDED);
		assertThat(holdStatus(offered.id())).isEqualTo("RELEASED");
		assertThat(timerStatus(offered.id(), AssignmentService.RESPONSE_ACTION)).isEqualTo("CANCELLED");
		AssignmentView released = get(accepted.id());
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.OCCURRENCE_ENDED);
		assertThat(commitmentActive(accepted.id())).isFalse();
		assertThat(slot(acceptedOn).status()).isEqualTo(StaffingSlotStatus.ENDED);
		// The provider is told that each visit was removed from their work (PR #128, open question 1).
		await().atMost(LISTENERS).until(() -> visitRemovedNotices() == 2);
	}

	/** The provider's notifications that a visit was removed from their work. */
	private long visitRemovedNotices() {
		return this.jdbc.sql("""
				SELECT count(*) FROM notifications
				WHERE notification_type = :type AND recipient_type = 'PROVIDER' AND recipient_id = :provider""")
			.param("type", VisitRemovedNotices.TYPE)
			.param("provider", this.provider)
			.query(Long.class)
			.single();
	}

	@Test
	void aRescheduledOccurrenceEndsItsWork() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView accepted = create(occurrence, AssignmentMode.RECORD_ACCEPTANCE);
		this.data.occurrenceStatus(occurrence, OccurrenceStatus.RESCHEDULED);

		publish(new OccurrenceStatusChanged(UuidV7.next(), ETHIOPIA, agreementOf(occurrence), occurrence,
				OccurrenceStatus.SCHEDULED, OccurrenceStatus.RESCHEDULED, null));
		awaitListeners();

		AssignmentView released = get(accepted.id());
		assertThat(released.status()).isEqualTo(AssignmentStatus.RELEASED);
		assertThat(released.ended().reason()).isEqualTo(AssignmentEndReason.OCCURRENCE_ENDED);
		assertThat(commitmentActive(accepted.id())).isFalse();
	}

	@Test
	void aStaleEventAboutAnOccurrenceThatIsOpenChangesNothing() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView accepted = create(occurrence, AssignmentMode.RECORD_ACCEPTANCE);

		publish(new OccurrenceStatusChanged(UuidV7.next(), ETHIOPIA, agreementOf(occurrence), occurrence,
				OccurrenceStatus.SCHEDULED, OccurrenceStatus.CANCELLED, null));
		awaitListeners();

		assertThat(get(accepted.id()).status()).isEqualTo(AssignmentStatus.ACCEPTED);
		assertThat(get(accepted.id()).lockVersion()).isEqualTo(accepted.lockVersion());
	}

	@Test
	void aRetimedOccurrenceCancelsThePendingWorkHeldForTheOldTimes() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView offered = create(occurrence, AssignmentMode.OFFER);
		this.jdbc.sql("""
				UPDATE occurrences SET starts_at = starts_at + interval '2 hours', ends_at = ends_at + interval '2 hours'
				WHERE id = :id""").param("id", occurrence).update();

		publish(generated(occurrence, List.of(occurrence), List.of()));
		awaitListeners();

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.OCCURRENCE_RETIMED);
		assertThat(holdStatus(offered.id())).isEqualTo("RELEASED");
		assertThat(slot(occurrence).attention()).containsExactly(StaffingAttention.OCCURRENCE_RETIMED);
	}

	@Test
	void pendingWorkMadeForTheNewTimesStaysWhenTheRetimingIsReportedLate() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView offered = create(occurrence, AssignmentMode.OFFER);

		publish(generated(occurrence, List.of(occurrence), List.of()));
		awaitListeners();

		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
	}

	@Test
	void anOccurrenceReportedBothEndedAndRetimedIsDecidedByItsStatusNow() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView offered = create(occurrence, AssignmentMode.OFFER);
		this.jdbc.sql("""
				UPDATE occurrences SET starts_at = starts_at + interval '2 hours', ends_at = ends_at + interval '2 hours'
				WHERE id = :id""").param("id", occurrence).update();

		// Open now, with the offer held for the old times: the retiming decides.
		publish(generated(occurrence, List.of(occurrence), List.of(occurrence)));
		awaitListeners();

		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(get(offered.id()).ended().reason()).isEqualTo(AssignmentEndReason.OCCURRENCE_RETIMED);
	}

	@Test
	void aCancelledOccurrenceInAGenerationRunEndsItsWork() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView offered = create(occurrence, AssignmentMode.OFFER);
		this.data.occurrenceStatus(occurrence, OccurrenceStatus.CANCELLED);

		publish(generated(occurrence, List.of(), List.of(occurrence)));
		awaitListeners();

		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(get(offered.id()).ended().reason()).isEqualTo(AssignmentEndReason.OCCURRENCE_ENDED);
	}

	@Test
	void aCancelledAgreementCancelsItsPendingWork() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView offered = create(occurrence, AssignmentMode.OFFER);
		UUID agreement = agreementOf(occurrence);
		// Locked for another reason, so scheduling keeps it open when the agreement is cancelled.
		MarketScope.run(ETHIOPIA, () -> this.agreements.lock(occurrence, LockReason.CUSTOMER_NOTIFIED));

		MarketScope.run(ETHIOPIA, () -> this.agreements.transition(agreement, AgreementEvent.CANCEL, STAFF, "test",
				"Example reason"));
		awaitListeners();

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		// Scheduling kept the visit open: the agreement ends the work.
		assertThat(MarketScope.call(ETHIOPIA, () -> this.agreements.occurrence(occurrence)).status().isOpen()).isTrue();
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.AGREEMENT_ENDED);
		assertThat(holdStatus(offered.id())).isEqualTo("RELEASED");
	}

	@Test
	void aCompletedAgreementCancelsItsPendingWork() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView offered = create(occurrence, AssignmentMode.OFFER);
		UUID agreement = agreementOf(occurrence);
		this.jdbc.sql("UPDATE agreements SET status = 'COMPLETED' WHERE id = :id").param("id", agreement).update();

		publish(new AgreementStatusChanged(UuidV7.next(), ETHIOPIA, agreement, AgreementStatus.ACTIVE,
				AgreementStatus.COMPLETED, AgreementEvent.COMPLETE));
		awaitListeners();

		AssignmentView cancelled = get(offered.id());
		assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
		assertThat(cancelled.ended().reason()).isEqualTo(AssignmentEndReason.AGREEMENT_ENDED);
	}

	@Test
	void aStaleReactionToAnAgreementThatIsActiveChangesNothing() {
		UUID occurrence = occurrence(VISIT_DAY);
		AssignmentView offered = create(occurrence, AssignmentMode.OFFER);

		MarketScope.run(ETHIOPIA, () -> this.reactions.agreementEnded(agreementOf(occurrence)));

		assertThat(get(offered.id()).status()).isEqualTo(AssignmentStatus.AWAITING_RESPONSE);
	}

	// ---- Helpers ----

	private UUID occurrence(LocalDate day) {
		UUID occurrence = this.data.occurrence(day, LocalTime.of(10, 0), Duration.ofHours(2));
		this.watched.add(occurrence);
		this.watched.add(agreementOf(occurrence));
		return occurrence;
	}

	private UUID agreementOf(UUID occurrence) {
		return MarketScope.call(ETHIOPIA, () -> this.agreements.occurrence(occurrence)).agreementId();
	}

	private AssignmentView create(UUID occurrence, AssignmentMode mode) {
		long lockVersion = MarketScope.call(ETHIOPIA, () -> this.staffing.get(occurrence)).lockVersion();
		NewAssignment.@Nullable RecordedAcceptance response = (mode == AssignmentMode.RECORD_ACCEPTANCE)
				? new NewAssignment.RecordedAcceptance(ResponseChannel.PHONE, NOW) : null;
		AssignmentView created = MarketScope.call(ETHIOPIA,
				() -> this.assignments.create(new NewAssignment(occurrence, lockVersion, occurrence, this.provider,
						mode, null, null, false, response), this.staff, "test-key-" + UuidV7.next(),
						"/api/v1/admin/occurrence-staffing/test/assignments"));
		this.watched.add(created.id());
		return created;
	}

	private AssignmentView get(UUID assignmentId) {
		return MarketScope.call(ETHIOPIA, () -> this.assignments.get(assignmentId));
	}

	private StaffingView.Slot slot(UUID occurrence) {
		return MarketScope.call(ETHIOPIA, () -> this.staffing.get(occurrence)).slots().getFirst();
	}

	/**
	 * Changes the provider's status as the provider module does, with its event (the test provider
	 * is inserted without the provider module's history, so its own transition cannot be used).
	 */
	private void providerStatus(ProviderStatus from, ProviderStatus to) {
		this.jdbc.sql("UPDATE providers SET status = :status WHERE id = :id")
			.param("status", to.name())
			.param("id", this.provider)
			.update();
		publish(new ProviderStatusChanged(UuidV7.next(), ETHIOPIA, this.provider, from, to));
	}

	private OccurrencesGenerated generated(UUID occurrence, List<UUID> retimed, List<UUID> cancelled) {
		return new OccurrencesGenerated(UuidV7.next(), ETHIOPIA, agreementOf(occurrence), List.of(), retimed, cancelled,
				List.of(), List.of());
	}

	private void publish(Object event) {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.events.publishEvent(event)));
	}

	private void awaitListeners() {
		ListenerCompletion.awaitFinished(this.jdbc, LISTENERS, () -> this.watched, () -> true);
	}

	private String holdStatus(UUID assignmentId) {
		return this.jdbc.sql("""
				SELECT b.hold_status FROM provider_time_blocks b JOIN assignments a ON a.hold_id = b.id
				WHERE a.id = :id""").param("id", assignmentId).query(String.class).single();
	}

	private boolean commitmentActive(UUID assignmentId) {
		return this.jdbc.sql("""
				SELECT b.active FROM provider_time_blocks b JOIN assignments a ON a.commitment_id = b.id
				WHERE a.id = :id""").param("id", assignmentId).query(Boolean.class).single();
	}

	private String timerStatus(UUID assignmentId, String action) {
		return this.jdbc.sql("SELECT status FROM shared_timer WHERE target_id = :id AND action = :action")
			.param("id", assignmentId)
			.param("action", action)
			.query(String.class)
			.single();
	}

}
