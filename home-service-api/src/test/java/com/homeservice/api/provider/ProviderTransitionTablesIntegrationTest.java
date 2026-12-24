package com.homeservice.api.provider;

import static com.homeservice.api.provider.ProviderFixtures.ALL;
import static com.homeservice.api.provider.ProviderFixtures.ETHIOPIA;
import static com.homeservice.api.provider.ProviderFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.provider.persistence.ProviderDocumentRepository;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

/**
 * The provider module's three transition tables, every row, guard, disallowed actor and missing
 * (state, event) pair, run against the database. Provider and stage events go through the
 * module's services and the result is read back from the stored status, its history and the side
 * effects observed; document events go through the module's document transition code with the
 * guard context of the fixtures (the services check the guards first and answer 422).
 */
@IntegrationTest
class ProviderTransitionTablesIntegrationTest {

	/** Sunday 10 January 2027, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2027-01-10T06:00:00Z");

	static final String REASON = "Test reason";

	@Autowired
	ApplicationContext context;

	@Autowired
	DocumentTransitions documentTransitions;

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
				if (from == ProviderStatus.ACTIVE && event == ProviderLifecycle.Event.ACTIVATE) {
					// Activating categories of an ACTIVE provider is no transition: the service
					// never applies this pair, so only the table can answer it.
					return ProviderLifecycle.TABLE.apply(from, event, actor, context);
				}
				UUID id = this.fixtures.applicant().id();
				if (event == ProviderLifecycle.Event.ACTIVATE && from == ProviderStatus.APPLICANT) {
					this.fixtures.readyForCleaning(id, null);
				}
				// An open document shows whether the record's documents were ended.
				UUID document = this.fixtures.document(ProviderDocumentKind.HEALTH_CERTIFICATE, id, null).id();
				this.fixtures.forceStatus(id, from);
				int entries = timeline(ProviderLifecycle.RECORD_TYPE, id).size();
				long version = this.fixtures.lockVersion(id);

				unwrapRejection(() -> switch (event) {
					case ACTIVATE -> this.fixtures.pipeline.activateCategories(id, version, List.of("cleaning"), null,
							actor, ALL);
					case SUSPEND -> this.fixtures.providers.suspend(id, version, REASON, actor, ALL);
					case REINSTATE -> this.fixtures.providers.reinstate(id, version, REASON, actor, ALL);
					case OFFBOARD -> this.fixtures.providers.offboard(id, version, REASON, actor, ALL);
					case CLOSE_APPLICATION -> this.fixtures.providers.closeApplication(id, version, REASON, actor, ALL);
				});

				List<StatusHistoryEntry> timeline = timeline(ProviderLifecycle.RECORD_TYPE, id);
				assertThat(timeline).hasSize(entries + 1);
				StatusHistoryEntry entry = timeline.getLast();
				assertThat(entry.previousStatus()).isEqualTo(from.name());
				assertThat(entry.event()).isEqualToIgnoringCase(event.name());
				ProviderStatus to = ProviderStatus.valueOf(entry.newStatus());
				assertThat(inEthiopia(() -> this.fixtures.providers.get(id, ALL, ProviderFixtures.STAFF)).status()).isEqualTo(to);
				List<SideEffect> sideEffects = this.fixtures.statusOf(document).equals("WITHDRAWN")
						? List.of(ProviderLifecycle.END_RECORD) : List.of();
				return new TransitionResult<>(ProviderLifecycle.TABLE.name(), from, event, to, entry.actor(),
						sideEffects);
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
				StageOutcome outcome = (event == StageOutcomeLifecycle.Event.PASS) ? StageOutcome.PASSED
						: StageOutcome.FAILED;

				unwrapRejection(() -> this.fixtures.pipeline.recordStageOutcome(id, this.fixtures.lockVersion(id),
						stage, outcome, null, "Test note", actor, ALL));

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
				assertThat(this.fixtures.jdbc.sql("select outcome from provider_stage_records where id = :id")
					.param("id", recordId)
					.query(String.class)
					.single()).isEqualTo(to.name());
				return new TransitionResult<>(StageOutcomeLifecycle.TABLE.name(), from, event, to, entry.actor(),
						List.of());
			})
			.tests();
	}

	// --- Document ---

	@TestFactory
	Stream<DynamicNode> theDocumentTable() {
		return TransitionTableTestFactory.forTable(DocumentLifecycle.TABLE, ProviderTransitionTablesTests.DOCUMENT_FIXTURES)
			.executor((from, event, actor, context) -> {
				UUID providerId = this.fixtures.applicant().id();
				UUID id = this.fixtures.document(ProviderDocumentKind.HEALTH_CERTIFICATE, providerId, null).id();
				this.fixtures.forceDocumentStatus(id, from);

				TransitionResult<ProviderDocumentStatus, DocumentLifecycle.Event> result = unwrapRejection(
					() -> this.fixtures.inTransaction(() -> this.documentTransitions.apply(
							this.documentRepository.findById(id).orElseThrow(), event, actor, context, "test-suite",
							null)));

				assertThat(this.fixtures.statusOf(id)).isEqualTo(result.to().name());
				assertThat(timeline(DocumentLifecycle.RECORD_TYPE, id).getLast().newStatus())
					.isEqualTo(result.to().name());
				return result;
			})
			.tests();
	}

	// --- Helpers ---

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
