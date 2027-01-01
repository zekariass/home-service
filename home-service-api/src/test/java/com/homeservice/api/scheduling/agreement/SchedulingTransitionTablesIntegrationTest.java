package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.ETHIOPIA;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.PROVIDER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.STAFF;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.billing.ListenerCompletion;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

/**
 * The three scheduling transition tables, every row, guard, disallowed actor and missing
 * (state, event) pair, run through the module's own transition code against the database: a
 * record is created, put in the {@code from} state (status and a history row, as a real earlier
 * transition would leave it), the event is applied the way the services apply it, and the stored
 * status and history are read back.
 */
@IntegrationTest
class SchedulingTransitionTablesIntegrationTest {

	/** Friday 1 September 2028, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	static final LocalDate VISIT_DAY = LocalDate.of(2028, 9, 9);

	static final String SOURCE = "test-suite";

	@Autowired
	AgreementService agreements;

	@Autowired
	ChangeRequestService changeRequests;

	@Autowired
	OccurrenceTransitions occurrenceTransitions;

	@Autowired
	OccurrenceVisitDay visitDay;

	@Autowired
	OccurrenceLeads leads;

	@Autowired
	StatusHistory history;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	SchedulingFixtures fixtures;

	String policyKey;

	/** Occurrences a lead row moved: fulfilment opens or touches their visit records from the event. */
	final List<UUID> leadMoved = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW.minus(Duration.ofDays(1)));
		this.fixtures = new SchedulingFixtures(this.versions, this.configTypes, this.jdbc);
		this.policyKey = SchedulingFixtures.freshPolicyKey();
		this.fixtures.publishIllustrativePolicies(this.policyKey);
		this.clock.fixAt(NOW);
	}

	@AfterEach
	void tearDown() {
		ListenerCompletion.thenCleanUp(() -> ListenerCompletion.awaitFinished(this.jdbc, Duration.ofSeconds(30),
				() -> this.leadMoved, () -> true), () -> {
					if (!this.leadMoved.isEmpty()) {
						Map<String, Object> ids = Map.of("ids", this.leadMoved);
						this.jdbc.sql("DELETE FROM shared_timer WHERE target_id IN (:ids)").params(ids).update();
						this.jdbc.sql("DELETE FROM fulfilment_visits WHERE occurrence_id IN (:ids)").params(ids).update();
					}
					this.fixtures.deleteCreated();
					this.clock.useSystemTime();
				});
	}

	// --- Agreement ---

	@TestFactory
	Stream<DynamicNode> theAgreementTable() {
		return TransitionTableTestFactory.forTable(AgreementLifecycle.TABLE, new AgreementFixtures())
			.executor((from, event, actor, context) -> {
				AgreementView agreement = this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
						(context.kind() == AgreementKind.PLACEMENT)
								? SchedulingFixtures.placement(this.policyKey, LocalDate.of(2028, 9, 4))
								: SchedulingFixtures.oneTimeOrder(this.policyKey, VISIT_DAY, LocalTime.of(9, 0)),
						CUSTOMER, "customer-app")));
				assertThat(agreement.kind()).isEqualTo(context.kind());
				force("agreements", SchedulingRecords.AGREEMENT, agreement.id(), agreement.status(), from);

				TransitionResult<AgreementStatus, AgreementEvent> result = inTransaction(() -> this.agreements
					.apply(this.agreements.agreement(agreement.id()), event, actor, SOURCE, null));

				assertThat(inEthiopia(() -> this.agreements.get(agreement.id())).status()).isEqualTo(result.to());
				assertThat(lastEntry(SchedulingRecords.AGREEMENT, agreement.id()).newStatus())
					.isEqualTo(result.to().name());
				return result;
			})
			.tests();
	}

	static final class AgreementFixtures
			implements TransitionTableTestFactory.Fixtures<AgreementStatus, AgreementEvent, AgreementLifecycle.Context> {

		@Override
		public AgreementLifecycle.Context passingContext(
				Transition<AgreementStatus, AgreementEvent, AgreementLifecycle.Context> row) {
			return new AgreementLifecycle.Context(
					(row.isGuarded() && row.guard().name().equals("is-placement")) ? AgreementKind.PLACEMENT
							: AgreementKind.ONE_TIME_ORDER);
		}

		@Override
		public Optional<AgreementLifecycle.Context> failingContext(
				Transition<AgreementStatus, AgreementEvent, AgreementLifecycle.Context> row) {
			return Optional.of(new AgreementLifecycle.Context(
					row.guard().name().equals("is-placement") ? AgreementKind.ONE_TIME_ORDER : AgreementKind.PLACEMENT));
		}

		@Override
		public AgreementLifecycle.Context anyContext(AgreementStatus state, AgreementEvent event) {
			return new AgreementLifecycle.Context(AgreementKind.ONE_TIME_ORDER);
		}

		/** A customer acts as the agreement's payer: only the payer may (owner question 4). */
		@Override
		public Actor actor(ActorType type) {
			return (type == ActorType.CUSTOMER) ? CUSTOMER
					: TransitionTableTestFactory.Fixtures.super.actor(type);
		}

	}

	// --- Occurrence ---

	@TestFactory
	Stream<DynamicNode> theOccurrenceTable() {
		return TransitionTableTestFactory
			.forTable(OccurrenceLifecycle.TABLE,
					new TransitionTableTestFactory.Fixtures<OccurrenceStatus, OccurrenceEvent, OccurrenceLifecycle.Context>() {

						/**
						 * The visit-day guards read the facts fulfilment passes, and the restore row the
						 * visit's hold mark: all of them hold.
						 */
						@Override
						public OccurrenceLifecycle.Context passingContext(
								Transition<OccurrenceStatus, OccurrenceEvent, OccurrenceLifecycle.Context> row) {
							return new OccurrenceLifecycle.Context(new VisitDayFacts(true, true, true), true);
						}

						/** The guard's own fact fails, the other one holds. */
						@Override
						public Optional<OccurrenceLifecycle.Context> failingContext(
								Transition<OccurrenceStatus, OccurrenceEvent, OccurrenceLifecycle.Context> row) {
							if (row.guard().name().equals("held-unpaid")) {
								return Optional.of(new OccurrenceLifecycle.Context(new VisitDayFacts(true, true, true), false));
							}
							return Optional.of(OccurrenceLifecycle.Context.visitDay(switch (row.guard().name()) {
								case "en-route-window-open", "missed-window-open" -> new VisitDayFacts(false, true, true);
								case "completion-evidence-accepted" -> new VisitDayFacts(true, false, true);
								case "no-access-report-pending" -> new VisitDayFacts(true, true, false);
								case "check-in-accepted-in-window" -> (row.from() == OccurrenceStatus.EN_ROUTE)
										? new VisitDayFacts(false, true, true) : new VisitDayFacts(true, false, true);
								default -> throw new IllegalArgumentException("Unknown guard " + row.guard().name());
							}));
						}

						@Override
						public OccurrenceLifecycle.Context anyContext(OccurrenceStatus state, OccurrenceEvent event) {
							return OccurrenceLifecycle.Context.NONE;
						}

					})
			.executor((from, event, actor, context) -> {
				OccurrenceView occurrence = onlyOccurrence(oneTimeOrder());
				force("occurrences", SchedulingRecords.OCCURRENCE, occurrence.id(), occurrence.status(), from);

				Optional<VisitDayEvent> visitDay = Arrays.stream(VisitDayEvent.values())
					.filter(candidate -> candidate.event() == event)
					.findFirst();
				Optional<LeadEvent> lead = Arrays.stream(LeadEvent.values())
					.filter(candidate -> candidate.event() == event)
					.findFirst();
				TransitionResult<OccurrenceStatus, OccurrenceEvent> result;
				if (lead.isPresent()) {
					// The lead rows through assignment's entry point, as assignment calls them.
					this.leadMoved.add(occurrence.id());
					inTransaction(() -> this.leads.apply(occurrence.id(), lead.get(), actor, SOURCE, null));
					result = OccurrenceLifecycle.TABLE.apply(from, event, actor, context);
				}
				else if (visitDay.isPresent()) {
					// The visit-day rows through fulfilment's entry point, as fulfilment calls them; the
					// result is the row the call took.
					inTransaction(() -> this.visitDay.apply(occurrence.id(), visitDay.get(), actor, context.facts(),
							SOURCE, null));
					result = OccurrenceLifecycle.TABLE.apply(from, event, actor, context);
				}
				else {
					result = inTransaction(
							() -> this.occurrenceTransitions.apply(this.agreements.occurrenceEntity(occurrence.id()), event,
									context, actor, SOURCE, null, null));
				}

				assertThat(inEthiopia(() -> this.agreements.occurrence(occurrence.id())).status()).isEqualTo(result.to());
				assertThat(lastEntry(SchedulingRecords.OCCURRENCE, occurrence.id()).newStatus())
					.isEqualTo(result.to().name());
				return result;
			})
			.tests();
	}

	/** Q2 (P1.E0-C): only staff undo a departure, never the provider (pinned, whatever the table says). */
	@Test
	void onlyStaffUndoADeparture() {
		OccurrenceView occurrence = onlyOccurrence(oneTimeOrder());
		force("occurrences", SchedulingRecords.OCCURRENCE, occurrence.id(), occurrence.status(), OccurrenceStatus.EN_ROUTE);
		assertThatThrownBy(() -> inTransaction(() -> this.visitDay.apply(occurrence.id(), VisitDayEvent.UNDO_DEPART,
				PROVIDER, VisitDayFacts.NONE, SOURCE, null)))
			.isInstanceOfSatisfying(TransitionRejectedException.class,
					rejected -> assertThat(rejected.reason()).isEqualTo(TransitionRejectedException.Reason.ACTOR_NOT_ALLOWED));
		assertThat(inEthiopia(() -> this.agreements.occurrence(occurrence.id())).status())
			.isEqualTo(OccurrenceStatus.EN_ROUTE);
		assertThat(inTransaction(() -> this.visitDay.apply(occurrence.id(), VisitDayEvent.UNDO_DEPART,
				STAFF, VisitDayFacts.NONE, SOURCE, null)).status())
			.isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
	}

	// --- Change request ---

	@TestFactory
	Stream<DynamicNode> theChangeRequestTable() {
		return TransitionTableTestFactory.forTable(ChangeRequestLifecycle.TABLE, new ChangeRequestFixtures())
			.executor((from, event, actor, context) -> {
				AgreementView order = oneTimeOrder();
				OccurrenceView occurrence = onlyOccurrence(order);
				// Operations decide a reschedule; the customer decides an extension.
				ChangeRequestView request = inEthiopia(() -> switch (context.kind()) {
					case RESCHEDULE -> this.changeRequests.request(
							new NewChangeRequest.Reschedule(occurrence.id(), LocalDateTime.of(2028, 9, 10, 10, 0)),
							CUSTOMER, "customer-app", null);
					case EXTENSION -> this.changeRequests.request(new NewChangeRequest.Extension(occurrence.id(),
							Duration.ofHours(1), Money.of("300.00", "ETB")), PROVIDER, "provider-app", null);
					default -> throw new IllegalArgumentException("No fixture for " + context.kind());
				});
				if (!context.targetChangeable()) {
					force("occurrences", SchedulingRecords.OCCURRENCE, occurrence.id(), occurrence.status(),
							OccurrenceStatus.COMPLETED);
				}
				force("change_requests", SchedulingRecords.CHANGE_REQUEST, request.id(), request.status(), from);

				TransitionResult<ChangeRequestStatus, ChangeRequestEvent> result = inTransaction(
						() -> this.changeRequests.transition(this.changeRequests.entity(request.id()), event, actor,
								SOURCE, null));

				assertThat(inEthiopia(() -> this.changeRequests.get(request.id())).status()).isEqualTo(result.to());
				assertThat(lastEntry(SchedulingRecords.CHANGE_REQUEST, request.id()).newStatus())
					.isEqualTo(result.to().name());
				return result;
			})
			.tests();
	}

	static final class ChangeRequestFixtures implements
			TransitionTableTestFactory.Fixtures<ChangeRequestStatus, ChangeRequestEvent, ChangeRequestLifecycle.Context> {

		@Override
		public ChangeRequestLifecycle.Context passingContext(
				Transition<ChangeRequestStatus, ChangeRequestEvent, ChangeRequestLifecycle.Context> row) {
			boolean byCustomer = row.isGuarded() && row.guard().name().equals("decided-by-customer");
			return new ChangeRequestLifecycle.Context(
					byCustomer ? ChangeRequestKind.EXTENSION : ChangeRequestKind.RESCHEDULE, true);
		}

		@Override
		public Optional<ChangeRequestLifecycle.Context> failingContext(
				Transition<ChangeRequestStatus, ChangeRequestEvent, ChangeRequestLifecycle.Context> row) {
			return Optional.of(switch (row.guard().name()) {
				case "decided-by-operations" -> new ChangeRequestLifecycle.Context(ChangeRequestKind.EXTENSION, true);
				case "decided-by-customer" -> new ChangeRequestLifecycle.Context(ChangeRequestKind.RESCHEDULE, true);
				case "target-still-changeable" -> new ChangeRequestLifecycle.Context(ChangeRequestKind.RESCHEDULE, false);
				default -> throw new IllegalArgumentException("Unknown guard " + row.guard().name());
			});
		}

		@Override
		public ChangeRequestLifecycle.Context anyContext(ChangeRequestStatus state, ChangeRequestEvent event) {
			return new ChangeRequestLifecycle.Context(ChangeRequestKind.RESCHEDULE, true);
		}

	}

	// --- Helpers ---

	private AgreementView oneTimeOrder() {
		return this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.oneTimeOrder(this.policyKey, VISIT_DAY, LocalTime.of(9, 0)), CUSTOMER,
				"customer-app")));
	}

	private OccurrenceView onlyOccurrence(AgreementView agreement) {
		List<OccurrenceView> occurrences = inEthiopia(() -> this.agreements.occurrences(agreement.id()));
		assertThat(occurrences).hasSize(1);
		return occurrences.getFirst();
	}

	/**
	 * Puts a record in a status the way an earlier transition would have left it: the status
	 * column and a history row continuing its timeline.
	 */
	private void force(String table, String recordType, UUID recordId, Enum<?> current, Enum<?> target) {
		if (current == target) {
			return;
		}
		this.jdbc.sql("UPDATE " + table + " SET status = :status WHERE id = :id AND market_id = :marketId")
			.param("status", target.name())
			.param("id", recordId)
			.param("marketId", ETHIOPIA)
			.update();
		inTransaction(() -> this.history.recordTransition(new StatusChange(recordType, recordId, ETHIOPIA,
				current.name(), target.name(), "TEST_SETUP", STAFF, SOURCE, "test setup", this.clock.instant())));
	}

	private StatusHistoryEntry lastEntry(String recordType, UUID recordId) {
		return inEthiopia(() -> this.history.timeline(ETHIOPIA, recordType, recordId)).getLast();
	}

	private <T> T inTransaction(Supplier<T> work) {
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		return inEthiopia(() -> transaction.execute(status -> work.get()));
	}

}
