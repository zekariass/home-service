package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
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
import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.BlockRow;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.NewBlock;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

/**
 * The hold transition table (assignment.yaml STATUS DOMAINS "Hold"), tested row by row, guard by
 * guard, actor by actor and for every (state, event) pair without a row (AGENTS.md, state
 * machines), through the module's transition path ({@link ProviderTime#end}): the block stores the
 * new status and becomes inactive, and the status history records it. Each case runs in a
 * transaction that is rolled back, so it leaves nothing behind.
 */
@IntegrationTest
class HoldLifecycleIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	@Autowired
	ProviderTime time;

	@Autowired
	TimeBlockQueries blocks;

	@Autowired
	StatusHistory history;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	static final TransitionTableTestFactory.Fixtures<ProviderHoldStatus, HoldEvent, HoldLifecycle.Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public HoldLifecycle.Context passingContext(
				Transition<ProviderHoldStatus, HoldEvent, HoldLifecycle.Context> row) {
			// EXPIRE needs its expiry reached; CONVERT needs it ahead.
			return (row.event() == HoldEvent.EXPIRE) ? new HoldLifecycle.Context(NOW, NOW)
					: new HoldLifecycle.Context(NOW, NOW.plus(Duration.ofHours(1)));
		}

		@Override
		public Optional<HoldLifecycle.Context> failingContext(
				Transition<ProviderHoldStatus, HoldEvent, HoldLifecycle.Context> row) {
			return Optional.of((row.event() == HoldEvent.EXPIRE)
					? new HoldLifecycle.Context(NOW, NOW.plus(Duration.ofHours(1)))
					: new HoldLifecycle.Context(NOW, NOW));
		}

		@Override
		public HoldLifecycle.Context anyContext(ProviderHoldStatus state, HoldEvent event) {
			return new HoldLifecycle.Context(NOW, NOW.plus(Duration.ofHours(1)));
		}

	};

	@TestFactory
	Stream<DynamicNode> holdTable() {
		return TransitionTableTestFactory.forTable(HoldLifecycle.TABLE, FIXTURES).executor(this::apply).tests();
	}

	/** Places a hold expiring at the context's expiry, puts it in {@code from}, and applies the event. */
	private TransitionResult<ProviderHoldStatus, HoldEvent> apply(ProviderHoldStatus from, HoldEvent event, Actor actor,
			HoldLifecycle.Context context) {
		this.clock.fixAt(context.now());
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> {
			status.setRollbackOnly();
			UUID provider = UuidV7.next();
			Instant starts = NOW.plus(Duration.ofDays(1));
			this.time.lock(provider);
			BlockRow placed = this.time.placeHold(new NewBlock(provider, "HOLD", "OFFER_VERSION", UuidV7.next(), 1,
					starts, starts.plus(Duration.ofHours(2)), 30, "ACTIVE", context.expiresAt()), "test");
			if (from != ProviderHoldStatus.ACTIVE) {
				this.blocks.endHold(placed.id(), placed.version(), from.name(), "test set-up", context.now());
				this.history.recordTransition(new StatusChange(HoldLifecycle.RECORD_TYPE, placed.id(), ETHIOPIA,
						"ACTIVE", from.name(), "TEST_SET_UP", Actor.system("test"), "test", "test set-up",
						context.now()));
			}
			BlockRow current = this.blocks.find(placed.id()).orElseThrow();
			TransitionResult<ProviderHoldStatus, HoldEvent> result = this.time.end(current, event, actor, null, "test");
			BlockRow stored = this.blocks.find(placed.id()).orElseThrow();
			if (!result.to().name().equals(stored.holdStatus()) || stored.active()) {
				throw new AssertionError("The hold stored " + stored.holdStatus() + ", active " + stored.active()
						+ ", not " + result.to());
			}
			return result;
		}));
	}

}
