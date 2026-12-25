package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.ETHIOPIA;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.provider.persistence.LeaveRequestRepository;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.provider.persistence.ProviderRepository;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;

/**
 * The provider module's four transition tables, every row, guard, disallowed actor and missing
 * (state, event) pair, run against the database through the module's transition code
 * ({@link ProviderTransitions}, {@link DocumentTransitions}, {@link LeaveTransitions}) with the guard context of the
 * fixtures (the services check the guards first and answer 409 or 422). The result is read back
 * from the stored status and its history, and its side effects from what they did: documents
 * withdrawn, leave cancelled, the ACTIVATION stage passed, timers scheduled or cancelled, files released and events
 * published.
 */
@IntegrationTest
@RecordApplicationEvents
class ProviderTransitionTablesIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final String REASON = "Test reason";

	static final LocalDate EXPIRES_ON = LocalDate.parse("2028-01-31");

	static final LocalDate LEAVE_STARTS_ON = LocalDate.parse("2027-02-01");

	@Autowired
	ApplicationContext context;

	@Autowired
	DocumentTransitions documentTransitions;

	@Autowired
	ProviderTransitions providerTransitions;

	@Autowired
	LeaveTransitions leaveTransitions;

	@Autowired
	LeaveRequestRepository leaveRepository;

	@Autowired
	DocumentExpiryTimers expiryTimers;

	@Autowired
	ProviderRecords records;

	@Autowired
	ProviderRepository providerRepository;

	@Autowired
	ApplicationEvents events;

	@Autowired
	ProviderDocumentRepository documentRepository;

	@Autowired
	TestClock clock;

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

	// --- Provider ---

	@TestFactory
	Stream<DynamicNode> theProviderTable() {
		return TransitionTableTestFactory.forTable(ProviderLifecycle.TABLE, ProviderTransitionTablesTests.PROVIDER_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = this.fixtures.applicant().id();
				// An open document shows whether the record's documents were ended, and open leave
				// (requested while the record was ACTIVE) whether it was cancelled.
				UUID document = this.fixtures.document(ProviderDocumentKind.HEALTH_CERTIFICATE, id, null).id();
				this.fixtures.forceStatus(id, ProviderStatus.ACTIVE);
				UUID leave = this.fixtures.leaveRequest(id, LEAVE_STARTS_ON, LEAVE_STARTS_ON.plusDays(2)).id();
				this.fixtures.forceStatus(id, from);
				int entries = timeline(ProviderLifecycle.RECORD_TYPE, id).size();
				this.events.clear();

				ProviderTransitions.StatusApplied applied = unwrapRejection(() -> this.fixtures
					.inTransaction(() -> this.providerTransitions.changeStatus(
							this.providerRepository.findById(id).orElseThrow(), event, actor, context, "test-suite",
							REASON)));

				List<StatusHistoryEntry> timeline = timeline(ProviderLifecycle.RECORD_TYPE, id);
				assertThat(timeline).hasSize(entries + 1);
				StatusHistoryEntry entry = timeline.getLast();
				assertThat(entry.previousStatus()).isEqualTo(from.name());
				assertThat(entry.event()).isEqualToIgnoringCase(event.name());
				ProviderStatus to = ProviderStatus.valueOf(entry.newStatus());
				assertThat(to).isEqualTo(applied.result().to());
				assertThat(inEthiopia(() -> this.fixtures.providers.get(id, ALL, ProviderFixtures.STAFF)).status())
					.isEqualTo(to);
				List<SideEffect> observed = new ArrayList<>();
				if (this.fixtures.statusOf(document).equals("WITHDRAWN")) {
					observed.add(ProviderLifecycle.END_RECORD);
				}
				if (this.fixtures.leaveStatusOf(leave).equals("CANCELLED")) {
					observed.add(ProviderLifecycle.CANCEL_OPEN_LEAVE);
				}
				if (stageOutcome(id, PipelineStage.ACTIVATION).equals("PASSED")) {
					observed.add(ProviderLifecycle.PASS_ACTIVATION_STAGE);
				}
				if (this.events.stream(ProviderStatusChanged.class)
					.anyMatch(published -> published.providerId().equals(id) && published.from() == from
							&& published.to() == to)) {
					observed.add(ProviderLifecycle.PUBLISH_STATUS_CHANGED);
				}
				return new TransitionResult<>(ProviderLifecycle.TABLE.name(), from, event, to, entry.actor(), observed);
			})
			.tests();
	}

	// --- Stage outcome ---

	@TestFactory
	Stream<DynamicNode> theStageOutcomeTable() {
		return TransitionTableTestFactory
			.forTable(StageOutcomeLifecycle.TABLE, ProviderTransitionTablesTests.STAGE_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID id = this.fixtures.applicant().id();
				PipelineStage stage = PipelineStage.SCREENING_CALL;
				if (from != StageOutcomeLifecycle.State.NOT_RECORDED) {
					this.fixtures.record(id, stage, StageOutcome.valueOf(from.name()), null, "Test set-up note");
				}
				// Eligibility changes are published for ACTIVE and SUSPENDED providers.
				this.fixtures.forceStatus(id, ProviderStatus.ACTIVE);
				StageOutcome outcome = (event == StageOutcomeLifecycle.Event.PASS) ? StageOutcome.PASSED
						: StageOutcome.FAILED;
				this.events.clear();

				unwrapRejection(() -> this.fixtures.inTransaction(() -> this.providerTransitions.recordStage(
						this.providerRepository.findById(id).orElseThrow(), stage, outcome, actor, context, null, null,
						"Test note", "test-suite")));

				UUID recordId = this.fixtures.jdbc
					.sql("select id from provider_stage_records where provider_id = :id and stage = :stage")
					.param("id", id)
					.param("stage", stage.name())
					.query(UUID.class)
					.single();
				List<StatusHistoryEntry> timeline = timeline(StageOutcomeLifecycle.RECORD_TYPE, recordId);
				assertThat(timeline).hasSize((from == StageOutcomeLifecycle.State.NOT_RECORDED) ? 1 : 2);
				StatusHistoryEntry entry = timeline.getLast();
				assertThat(entry.event()).isEqualToIgnoringCase(event.name());
				StageOutcomeLifecycle.State to = StageOutcomeLifecycle.State.valueOf(entry.newStatus());
				assertThat(stageOutcome(id, stage)).isEqualTo(to.name());
				List<SideEffect> observed = this.events.stream(ProviderEligibilityChanged.class)
					.anyMatch(published -> published.providerId().equals(id))
						? List.of(StageOutcomeLifecycle.PUBLISH_ELIGIBILITY_CHANGED) : List.of();
				return new TransitionResult<>(StageOutcomeLifecycle.TABLE.name(), from, event, to, entry.actor(),
						observed);
			})
			.tests();
	}

	// --- Document ---

	@TestFactory
	Stream<DynamicNode> theDocumentTable() {
		return TransitionTableTestFactory.forTable(DocumentLifecycle.TABLE, ProviderTransitionTablesTests.DOCUMENT_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID providerId = this.fixtures.applicant().id();
				// Eligibility changes are published for ACTIVE and SUSPENDED providers.
				this.fixtures.forceStatus(providerId, ProviderStatus.ACTIVE);
				UUID id = this.fixtures.document(ProviderDocumentKind.HEALTH_CERTIFICATE, providerId, EXPIRES_ON).id();
				// A file shows whether the files were deleted; timers, whether they were cancelled.
				this.fixtures.addAvailableFile(id);
				this.fixtures.forceDocumentStatus(id, from);
				if (from == ProviderDocumentStatus.VERIFIED) {
					inEthiopia(() -> this.fixtures.inTransaction(() -> {
						this.expiryTimers.schedule(this.documentRepository.findById(id).orElseThrow(),
								this.records.settings().documentExpiryWarningDays(), this.records.timeZone(),
								this.records.now());
						return null;
					}));
				}
				boolean hadTimers = !this.fixtures.timersOf(id).isEmpty();
				this.events.clear();

				DocumentTransitions.Applied applied = unwrapRejection(
					() -> this.fixtures.inTransaction(() -> this.documentTransitions.apply(
							this.documentRepository.findById(id).orElseThrow(), event, actor, context, "test-suite",
							null)));

				TransitionResult<ProviderDocumentStatus, DocumentLifecycle.Event> result = applied.result();
				assertThat(this.fixtures.statusOf(id)).isEqualTo(result.to().name());
				assertThat(timeline(DocumentLifecycle.RECORD_TYPE, id).getLast().newStatus())
					.isEqualTo(result.to().name());
				List<Timer> timers = this.fixtures.timersOf(id);
				List<SideEffect> observed = new ArrayList<>();
				if (!hadTimers && !timers.isEmpty()
						&& timers.stream().allMatch(timer -> timer.status() == TimerStatus.SCHEDULED)) {
					observed.add(DocumentLifecycle.SCHEDULE_EXPIRY_TIMERS);
				}
				if (hadTimers && timers.stream().allMatch(timer -> timer.status() == TimerStatus.CANCELLED)) {
					observed.add(DocumentLifecycle.CANCEL_EXPIRY_TIMERS);
				}
				if (!applied.filesToDelete().isEmpty() && this.fixtures.jdbc
					.sql("select count(*) from provider_document_files where document_id = :id and status <> 'REJECTED'")
					.param("id", id)
					.query(Long.class)
					.single() == 0) {
					observed.add(DocumentLifecycle.DELETE_FILES);
				}
				if (this.events.stream(ProviderEligibilityChanged.class)
					.anyMatch(published -> published.providerId().equals(providerId))) {
					observed.add(DocumentLifecycle.PUBLISH_ELIGIBILITY_CHANGED);
				}
				return new TransitionResult<>(result.table(), result.from(), result.event(), result.to(),
						result.actor(), observed);
			})
			.tests();
	}

	// --- Leave request ---

	@TestFactory
	Stream<DynamicNode> theLeaveTable() {
		return TransitionTableTestFactory.forTable(LeaveLifecycle.TABLE, ProviderTransitionTablesTests.LEAVE_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID providerId = this.fixtures.active().id();
				UUID id = this.fixtures.leaveRequest(providerId, LEAVE_STARTS_ON, LEAVE_STARTS_ON.plusDays(2)).id();
				this.fixtures.forceLeaveStatus(id, from);
				this.events.clear();

				TransitionResult<LeaveRequestStatus, LeaveLifecycle.Event> result = unwrapRejection(
						() -> this.fixtures.inTransaction(() -> this.leaveTransitions.apply(
								this.leaveRepository.findById(id).orElseThrow(), event, actor, context, null, null)));

				assertThat(this.fixtures.leaveStatusOf(id)).isEqualTo(result.to().name());
				StatusHistoryEntry entry = timeline(LeaveLifecycle.RECORD_TYPE, id).getLast();
				assertThat(entry.previousStatus()).isEqualTo(from.name());
				assertThat(entry.newStatus()).isEqualTo(result.to().name());
				List<SideEffect> observed = new ArrayList<>();
				if (this.events.stream(ProviderAvailabilityChanged.class)
					.anyMatch(published -> published.providerId().equals(providerId))) {
					observed.add(LeaveLifecycle.PUBLISH_AVAILABILITY_CHANGED);
				}
				if (this.events.stream(ProviderLeaveRequestDecided.class)
					.anyMatch(published -> published.leaveRequestId().equals(id) && published.status() == result.to())) {
					observed.add(LeaveLifecycle.PUBLISH_DECIDED);
				}
				return new TransitionResult<>(result.table(), result.from(), result.event(), result.to(),
						entry.actor(), observed);
			})
			.tests();
	}

	// --- Helpers ---

	private String stageOutcome(UUID providerId, PipelineStage stage) {
		return this.fixtures.jdbc
			.sql("select coalesce(max(outcome), 'NONE') from provider_stage_records where provider_id = :id and stage = :stage")
			.param("id", providerId)
			.param("stage", stage.name())
			.query(String.class)
			.single();
	}

	private List<StatusHistoryEntry> timeline(String recordType, UUID recordId) {
		return inEthiopia(() -> this.fixtures.history.timeline(ETHIOPIA, recordType, recordId));
	}

	/** Lets the table's rejection through, as the generated tests expect it. */
	private static <T> T unwrapRejection(Supplier<T> operation) {
		try {
			return inEthiopia(operation);
		}
		catch (ProviderStateConflictException conflict) {
			if (conflict.getCause() instanceof TransitionRejectedException rejection) {
				throw rejection;
			}
			throw conflict;
		}
	}

}
