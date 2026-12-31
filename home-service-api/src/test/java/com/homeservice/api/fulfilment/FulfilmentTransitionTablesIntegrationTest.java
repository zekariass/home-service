package com.homeservice.api.fulfilment;

import static com.homeservice.api.fulfilment.FulfilmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.fulfilment.persistence.CheckInEntity;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.NoAccessReportEntity;
import com.homeservice.api.fulfilment.persistence.NoAccessReportRepository;
import com.homeservice.api.fulfilment.persistence.RatingEntity;
import com.homeservice.api.fulfilment.persistence.RatingRepository;
import com.homeservice.api.fulfilment.persistence.VisitAlertEntity;
import com.homeservice.api.fulfilment.persistence.VisitAlertRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

import jakarta.persistence.EntityManager;

/**
 * Fulfilment's own transition tables (fulfilment.yaml, the check-in verification, the visit alert, the
 * no-access report and the rating's visibility),
 * each row, disallowed actor and missing (state, event) pair run through the module's transition path
 * ({@link VisitSteps#decide}, {@link VisitAlerts}) on a fresh record, in a transaction that rolls back.
 * The occurrence's visit-day rows are scheduling's table, tested in
 * {@code SchedulingTransitionTablesIntegrationTest}.
 */
@IntegrationTest
class FulfilmentTransitionTablesIntegrationTest {

	static final Instant NOW = Instant.parse("2033-06-01T06:00:00Z");

	static final UUID STAFF_USER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1a03");

	@Autowired
	VisitRepository visits;

	@Autowired
	CheckInRepository checkIns;

	@Autowired
	VisitAlertRepository alertRows;

	@Autowired
	VisitSteps steps;

	@Autowired
	NoAccessReportRepository reportRows;

	@Autowired
	NoAccessReports noAccessReports;

	@Autowired
	VisitAlerts alerts;

	@Autowired
	RatingRepository ratingRows;

	@Autowired
	RatingService ratings;

	@Autowired
	StatusHistory history;

	@Autowired
	EntityManager entityManager;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	@TestFactory
	Stream<DynamicNode> theCheckInVerificationTable() {
		return TransitionTableTestFactory.forTable(CheckInVerificationLifecycle.TABLE,
				new Unguarded<CheckInVerification, CheckInVerificationLifecycle.Event, CheckInVerificationLifecycle.Context>(
						CheckInVerificationLifecycle.Context.NONE))
			.executor(this::decide)
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theVisitAlertTable() {
		return TransitionTableTestFactory.forTable(VisitAlertLifecycle.TABLE,
				new Unguarded<VisitAlertStatus, VisitAlertLifecycle.Event, VisitAlertLifecycle.Context>(
						VisitAlertLifecycle.Context.NONE))
			.executor(this::alert)
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theNoAccessReportTable() {
		return TransitionTableTestFactory.forTable(NoAccessReportLifecycle.TABLE,
				new Unguarded<NoAccessReportStatus, NoAccessReportLifecycle.Event, NoAccessReportLifecycle.Context>(
						NoAccessReportLifecycle.Context.NONE))
			.executor(this::noAccess)
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theRatingTable() {
		return TransitionTableTestFactory
			.forTable(RatingLifecycle.TABLE,
					new Unguarded<RatingVisibility, RatingLifecycle.Event, RatingLifecycle.Context>(
							RatingLifecycle.Context.NONE))
			.executor(this::moderate)
			.tests();
	}

	/** A rating stored in {@code from} (its history starting there), moderated through {@link RatingService}. */
	private TransitionResult<RatingVisibility, RatingLifecycle.Event> moderate(RatingVisibility from,
			RatingLifecycle.Event event, Actor actor, RatingLifecycle.Context context) {
		this.clock.fixAt(NOW);
		return MarketScope.call(ETHIOPIA, () -> Objects.requireNonNull(this.transactions.execute(status -> {
			status.setRollbackOnly();
			VisitEntity visit = freshVisit();
			RatingEntity rating = this.ratingRows.saveAndFlush(
					new RatingEntity(visit.id(), visit.getOccurrenceId(), UuidV7.next(), 4, null, NOW, NOW));
			this.jdbc.sql("UPDATE fulfilment_ratings SET visibility = :visibility WHERE id = :id")
				.param("visibility", from.name())
				.param("id", rating.id())
				.update();
			this.entityManager.refresh(rating);
			this.history.recordTransition(StatusChange.created(FulfilmentRecords.RATING, rating.id(), ETHIOPIA, from,
					"TEST_SET_UP", Actor.system("test"), "test", null, NOW));
			TransitionResult<RatingVisibility, RatingLifecycle.Event> result = this.ratings.moderateLocked(rating,
					List.of(), event, actor, STAFF_USER, RatingModerationReason.OTHER, null);
			this.entityManager.clear();
			assertThat(this.ratingRows.findById(rating.id()).orElseThrow().getVisibility()).isEqualTo(result.to());
			return result;
		})));
	}

	/** A no-access report stored in {@code from} (its history starting there), changed through {@link NoAccessReports}. */
	private TransitionResult<NoAccessReportStatus, NoAccessReportLifecycle.Event> noAccess(NoAccessReportStatus from,
			NoAccessReportLifecycle.Event event, Actor actor, NoAccessReportLifecycle.Context context) {
		this.clock.fixAt(NOW);
		return MarketScope.call(ETHIOPIA, () -> Objects.requireNonNull(this.transactions.execute(status -> {
			status.setRollbackOnly();
			VisitEntity visit = freshVisit();
			NoAccessReportEntity report = this.reportRows.saveAndFlush(new NoAccessReportEntity(visit.id(), UuidV7.next(),
					NoAccessReason.NO_ONE_HOME, NOW, null, null, null));
			boolean decided = from == NoAccessReportStatus.CONFIRMED || from == NoAccessReportStatus.REJECTED;
			this.jdbc.sql("UPDATE fulfilment_no_access_reports SET status = :status, decided_by_staff_id = :staff, "
					+ "decided_at = :at WHERE id = :id")
				.param("status", from.name())
				.param("staff", decided ? STAFF_USER : null)
				.param("at", decided ? Timestamp.from(NOW) : null)
				.param("id", report.id())
				.update();
			this.entityManager.refresh(report);
			this.history.recordTransition(StatusChange.created(FulfilmentRecords.NO_ACCESS_REPORT, report.id(),
					ETHIOPIA, from, "TEST_SET_UP", Actor.system("test"), "test", null, NOW));
			NoAccessReports.Later later = (event == NoAccessReportLifecycle.Event.WITHDRAW)
					? this.noAccessReports.withdrawLater(visit, report, actor, "test", NOW)
					: this.noAccessReports.decideLater(visit, report, event, actor, STAFF_USER, "test", NOW);
			later.runnable().run();
			this.entityManager.clear();
			assertThat(this.reportRows.findById(report.id()).orElseThrow().getStatus()).isEqualTo(later.result().to());
			return later.result();
		})));
	}

	/** A check-in stored in {@code from} (its history starting there), decided through {@link VisitSteps#decide}. */
	private TransitionResult<CheckInVerification, CheckInVerificationLifecycle.Event> decide(CheckInVerification from,
			CheckInVerificationLifecycle.Event event, Actor actor, CheckInVerificationLifecycle.Context context) {
		this.clock.fixAt(NOW);
		return MarketScope.call(ETHIOPIA, () -> Objects.requireNonNull(this.transactions.execute(status -> {
			status.setRollbackOnly();
			VisitEntity visit = freshVisit();
			CheckInEntity checkIn = this.checkIns
				.saveAndFlush(CheckInEntity.byCode(visit.id(), CheckInMethod.CODE, UuidV7.next(), NOW, null, false));
			this.jdbc.sql("UPDATE fulfilment_check_ins SET verification = :status WHERE id = :id")
				.param("status", from.name())
				.param("id", checkIn.id())
				.update();
			this.entityManager.refresh(checkIn);
			this.history.recordTransition(StatusChange.created(FulfilmentRecords.CHECK_IN, checkIn.id(), ETHIOPIA, from,
					"TEST_SET_UP", Actor.system("test"), "test", null, NOW));
			TransitionResult<CheckInVerification, CheckInVerificationLifecycle.Event> result = this.steps.decide(checkIn,
					event, actor, STAFF_USER, "Test decision", "test", NOW);
			this.entityManager.clear();
			assertThat(this.checkIns.findById(checkIn.id()).orElseThrow().getVerification()).isEqualTo(result.to());
			return result;
		})));
	}

	/** An alert stored in {@code from} (its history starting there), changed through {@link VisitAlerts}. */
	private TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> alert(VisitAlertStatus from,
			VisitAlertLifecycle.Event event, Actor actor, VisitAlertLifecycle.Context context) {
		this.clock.fixAt(NOW);
		return MarketScope.call(ETHIOPIA, () -> Objects.requireNonNull(this.transactions.execute(status -> {
			status.setRollbackOnly();
			VisitEntity visit = freshVisit();
			VisitAlertEntity alert = this.alertRows.saveAndFlush(
					new VisitAlertEntity(visit.id(), visit.getOccurrenceId(), VisitAlertKind.LATE_CHECK_IN, NOW));
			if (from == VisitAlertStatus.RESOLVED) {
				this.jdbc.sql("UPDATE fulfilment_visit_alerts SET status = 'RESOLVED', resolved_at = :at, "
						+ "outcome = 'OTHER' WHERE id = :id")
					.param("at", Timestamp.from(NOW))
					.param("id", alert.id())
					.update();
			}
			else {
				this.jdbc.sql("UPDATE fulfilment_visit_alerts SET status = :status WHERE id = :id")
					.param("status", from.name())
					.param("id", alert.id())
					.update();
			}
			this.entityManager.refresh(alert);
			this.history.recordTransition(StatusChange.created(FulfilmentRecords.ALERT, alert.id(), ETHIOPIA, from,
					"TEST_SET_UP", Actor.system("test"), "test", null, NOW));
			TransitionResult<VisitAlertStatus, VisitAlertLifecycle.Event> result = switch (event) {
				case ACKNOWLEDGE -> this.alerts.acknowledge(alert, actor, STAFF_USER, "test", NOW);
				case RESOLVE -> this.alerts.resolve(alert, VisitAlertOutcome.OTHER, actor,
						actor.type() == ActorType.STAFF ? STAFF_USER : null,
						"Test resolution", "test", NOW);
			};
			this.entityManager.clear();
			assertThat(this.alertRows.findById(alert.id()).orElseThrow().getStatus()).isEqualTo(result.to());
			return result;
		})));
	}

	private VisitEntity freshVisit() {
		return this.visits.saveAndFlush(new VisitEntity(UuidV7.next(), UuidV7.next(), new byte[CheckInCodes.SEED_BYTES]));
	}

	/** Fixtures for a table without guards: every context passes. */
	private record Unguarded<S extends Enum<S>, E extends Enum<E>, C>(C context)
			implements TransitionTableTestFactory.Fixtures<S, E, C> {

		@Override
		public C passingContext(Transition<S, E, C> row) {
			return this.context;
		}

		@Override
		public C anyContext(S state, E event) {
			return this.context;
		}

	}

}
