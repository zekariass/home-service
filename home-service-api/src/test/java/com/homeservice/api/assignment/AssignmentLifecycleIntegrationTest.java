package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.assignment.AssignmentLifecycle.Context;
import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.assignment.persistence.AssignmentQueries.AssignmentRow;
import com.homeservice.api.assignment.persistence.AssignmentQueries.End;
import com.homeservice.api.assignment.persistence.AssignmentQueries.Pay;
import com.homeservice.api.assignment.persistence.AssignmentQueries.PayLineRow;
import com.homeservice.api.assignment.persistence.StaffingQueries;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

/**
 * The assignment transition table (assignment.yaml STATUS DOMAINS "Assignment"), tested row by
 * row, guard by guard, actor by actor and for every (state, event) pair without a row (AGENTS.md,
 * state machines), through the one path every status change of a stored assignment takes
 * ({@link AssignmentService#transition}): the row stores the new status, the staffing record's
 * version moves on, and the StatusHistory records the change. Each case runs in a transaction that
 * is rolled back, so it leaves nothing behind but nothing is committed either.
 */
@IntegrationTest
class AssignmentLifecycleIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	@Autowired
	AssignmentService service;

	@Autowired
	AssignmentQueries assignments;

	@Autowired
	StaffingQueries staffing;

	@Autowired
	StatusHistory history;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	static final Set<AssignmentStatus> FINAL = EnumSet.of(AssignmentStatus.DECLINED, AssignmentStatus.EXPIRED,
			AssignmentStatus.CANCELLED, AssignmentStatus.RELEASED);

	static final End ENDED = new End(NOW, AssignmentEndReason.WITHDRAWN_BY_STAFF.name(), null, null, null);

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	/** Every guard passes: the hold is ACTIVE, the approval settled, the window open and the occurrence allows it. */
	static Context passing(boolean quiet) {
		return new Context(true, true, quiet, true, true);
	}

	static final TransitionTableTestFactory.Fixtures<AssignmentStatus, AssignmentEvent, Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public Context passingContext(Transition<AssignmentStatus, AssignmentEvent, Context> row) {
			return passing(row.event() == AssignmentEvent.OFFER_DEFERRED);
		}

		@Override
		public Optional<Context> failingContext(Transition<AssignmentStatus, AssignmentEvent, Context> row) {
			if (!row.isGuarded()) {
				return Optional.empty();
			}
			return Optional.of(switch (row.event()) {
				// Sent outside the quiet hours, a deferred offer's guard fails; inside them, an offer's.
				case OFFER -> passing(true);
				case OFFER_DEFERRED -> passing(false);
				// The hold ended.
				case ACCEPT, RECORD_ACCEPTANCE -> new Context(false, true, false, true, true);
				// The visit has begun for a LEAD.
				case RELEASE -> new Context(true, true, false, true, false);
				// The visit has set off or started: too late to withdraw in the app.
				case WITHDRAW -> new Context(true, true, false, true, false);
				default -> throw new IllegalStateException("No failing context for " + row);
			});
		}

		@Override
		public Context anyContext(AssignmentStatus state, AssignmentEvent event) {
			return passing(false);
		}

	};

	@TestFactory
	Stream<DynamicNode> assignmentTable() {
		return TransitionTableTestFactory.forTable(AssignmentLifecycle.TABLE, FIXTURES).executor(this::apply).tests();
	}

	/**
	 * Stores an assignment in {@code from} (its history starting there) on a fresh staffing record,
	 * applies the event through the service's transition path, and checks what was stored.
	 */
	private TransitionResult<AssignmentStatus, AssignmentEvent> apply(AssignmentStatus from, AssignmentEvent event,
			Actor actor, Context context) {
		this.clock.fixAt(NOW);
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> {
			status.setRollbackOnly();
			UUID occurrence = UuidV7.next();
			this.staffing.insertDefault(occurrence, UuidV7.next(), NOW);
			long before = this.staffing.find(occurrence).orElseThrow().version();
			AssignmentRow row = new AssignmentRow(UuidV7.next(), occurrence, occurrence, UuidV7.next(), "LEAD",
					from.name(), AssignmentMode.OFFER.name(), null, null, null, null, null,
					new Pay(Money.of("200.00", "ETB"), false, "ledger.pay-book/test/1", "0".repeat(64), NOW), null,
					null, null, FINAL.contains(from) ? ENDED : null, null, 0, NOW);
			this.assignments.insert(row, List.of(new PayLineRow("ALLOWANCE", Money.of("200.00", "ETB"), null)), NOW);
			this.history.recordTransition(StatusChange.created(AssignmentLifecycle.RECORD_TYPE, row.id(), ETHIOPIA, from,
					"TEST_SET_UP", Actor.system("test"), "test", null, NOW));
			// The row carries what the flows set with a final status (the database requires it): the
			// table's answer for the same inputs says whether this change ends the assignment.
			AssignmentRow sent = row;
			try {
				if (FINAL.contains(AssignmentLifecycle.TABLE.apply(from, event, actor, context).to())) {
					sent = row.withEnd(ENDED);
				}
			}
			catch (TransitionRejectedException ex) {
				// The service's path must refuse it the same way.
			}
			AssignmentService.Changed changed = this.service.transition(sent, event, actor, context, "test", null);
			AssignmentRow stored = this.assignments.find(row.id()).orElseThrow();
			List<StatusHistoryEntry> timeline = this.history.timeline(ETHIOPIA, AssignmentLifecycle.RECORD_TYPE,
					row.id());
			if (!stored.status().equals(changed.result().to().name()) || stored.version() != 1
					|| this.staffing.find(occurrence).orElseThrow().version() != before + 1 || timeline.size() != 2
					|| !timeline.getLast().newStatus().equals(changed.result().to().name())) {
				throw new AssertionError("Stored " + stored.status() + " at version " + stored.version()
						+ " with history " + timeline + ", not " + changed.result().to());
			}
			return changed.result();
		}));
	}

}
