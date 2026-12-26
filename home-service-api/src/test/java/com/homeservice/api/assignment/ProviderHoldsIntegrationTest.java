package com.homeservice.api.assignment;

import static com.homeservice.api.assignment.AssignmentTestData.BOLE_PIN;
import static com.homeservice.api.assignment.AssignmentTestData.ETHIOPIA;
import static com.homeservice.api.assignment.AssignmentTestData.cleaner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.NewBlock;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Holds of provider time against PostgreSQL (assignment.yaml HOLDS, CONCURRENCY): two concurrent
 * holds of one provider for overlapping times, of which exactly one succeeds; the exclusion
 * constraint that refuses an overlapping active block whatever path inserts it; the travel buffer;
 * superseding, releasing and expiring a hold, with its timer and lazy expiry.
 */
@IntegrationTest
class ProviderHoldsIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** Tuesday 10:00 to 12:00 in Addis Ababa. */
	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final Instant ENDS = STARTS.plus(Duration.ofHours(2));

	static final Instant EXPIRES = NOW.plus(Duration.ofHours(24));

	@Autowired
	ApplicationContext context;

	@Autowired
	ProviderHolds holds;

	@Autowired
	TimeBlockQueries blocks;

	@Autowired
	Timers timers;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	@Autowired
	ProviderTime time;

	AssignmentTestData data;

	UUID provider;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.data = new AssignmentTestData(this.context);
		this.provider = this.data.provider(cleaner("Abebe", BOLE_PIN), NOW);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	/**
	 * Done-when 1: two transactions hold one provider for overlapping times at the same moment; one
	 * succeeds and the other fails with a provider-hold conflict. Repeated, because a race that is
	 * lost only sometimes would pass once by luck.
	 */
	@RepeatedTest(5)
	void twoConcurrentHoldsOfOneProviderForOverlappingTimesOneFails() throws Exception {
		UUID first = this.data.offer();
		UUID second = this.data.offer();
		CyclicBarrier start = new CyclicBarrier(2);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<Object> a = pool.submit(attempt(start, first, STARTS, ENDS));
			Future<Object> b = pool.submit(attempt(start, second, STARTS.plus(Duration.ofMinutes(30)),
					ENDS.plus(Duration.ofMinutes(30))));
			List<Object> outcomes = List.of(a.get(60, TimeUnit.SECONDS), b.get(60, TimeUnit.SECONDS));

			assertThat(outcomes).filteredOn(ProviderHoldView.class::isInstance).hasSize(1);
			assertThat(outcomes).filteredOn(ProviderHoldConflictException.class::isInstance).hasSize(1);
			assertThat(activeBlocks()).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	/**
	 * The provider's work lock, not only the constraint, orders two holds of one provider: while
	 * another transaction holds the lock, placing a hold waits, and goes on when it ends. The lock
	 * row is committed first, so the hold waits on the row lock ({@code FOR UPDATE}), not on the
	 * other transaction's uncommitted insert of that row.
	 */
	@Test
	void placingAHoldWaitsForTheProvidersWorkLock() throws Exception {
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.time.lock(this.provider)));
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> holder = pool.submit(() -> MarketScope.run(ETHIOPIA,
					() -> this.transactions.executeWithoutResult(status -> {
						this.time.lock(this.provider);
						locked.countDown();
						try {
							release.await(60, TimeUnit.SECONDS);
						}
						catch (InterruptedException ex) {
							Thread.currentThread().interrupt();
						}
					})));
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
			UUID offer = this.data.offer();
			Future<ProviderHoldView> hold = pool.submit(() -> MarketScope.call(ETHIOPIA,
					() -> this.holds.placeForOffer(offer, 1, this.provider, STARTS, ENDS, EXPIRES)));

			Thread.sleep(2_000);
			assertThat(hold.isDone()).as("the hold waits while another transaction holds the lock").isFalse();

			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
			assertThat(hold.get(30, TimeUnit.SECONDS).status()).isEqualTo(ProviderHoldStatus.ACTIVE);
		}
		finally {
			release.countDown();
			pool.shutdownNow();
		}
	}

	private Callable<Object> attempt(CyclicBarrier start, UUID offerId, Instant startsAt, Instant endsAt) {
		return () -> {
			start.await(30, TimeUnit.SECONDS);
			try {
				return MarketScope.call(ETHIOPIA,
						() -> this.holds.placeForOffer(offerId, 1, this.provider, startsAt, endsAt, EXPIRES));
			}
			catch (ProviderHoldConflictException ex) {
				return ex;
			}
		};
	}

	/**
	 * The database itself refuses an overlapping active block, without the provider lock and the
	 * check before the insert (SQLSTATE 23P01), and accepts one that only touches the other's end,
	 * or overlaps a block that is no longer active.
	 */
	@Test
	void theExclusionConstraintRefusesOverlappingActiveBlocks() {
		UUID offer = this.data.offer();
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> {
			this.blocks.insert(hold(offer, 1, STARTS, ENDS, 30), NOW);
		}));

		assertThatThrownBy(() -> MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(
				status -> this.blocks.insert(hold(this.data.offer(), 1, ENDS.plus(Duration.ofMinutes(29)),
						ENDS.plus(Duration.ofHours(1)), 30), NOW))))
			.isInstanceOf(TimeBlockQueries.OverlapException.class)
			.hasCauseInstanceOf(DataIntegrityViolationException.class);

		UUID adjacent = this.data.offer();
		MarketScope.run(ETHIOPIA, () -> this.transactions.executeWithoutResult(status -> this.blocks
			.insert(hold(adjacent, 1, ENDS.plus(Duration.ofMinutes(30)), ENDS.plus(Duration.ofHours(1)), 30), NOW)));
		assertThat(activeBlocks()).isEqualTo(2);
	}

	@Test
	void aHoldKeepsTheTravelBufferAfterItsEnd() {
		MarketScope.run(ETHIOPIA,
				() -> this.holds.placeForOffer(this.data.offer(), 1, this.provider, STARTS, ENDS, EXPIRES));

		assertThatThrownBy(() -> MarketScope.run(ETHIOPIA, () -> this.holds.placeForOffer(this.data.offer(), 1,
				this.provider, ENDS.plus(Duration.ofMinutes(15)), ENDS.plus(Duration.ofHours(1)), EXPIRES)))
			.isInstanceOf(ProviderHoldConflictException.class);
		assertThatThrownBy(() -> MarketScope.run(ETHIOPIA, () -> this.holds.placeForOffer(this.data.offer(), 1,
				this.provider, STARTS.minus(Duration.ofHours(1)), STARTS.minus(Duration.ofMinutes(15)), EXPIRES)))
			.as("the earlier work's buffer reaches into this hold")
			.isInstanceOf(ProviderHoldConflictException.class);
		ProviderHoldView after = MarketScope.call(ETHIOPIA, () -> this.holds.placeForOffer(this.data.offer(), 1,
				this.provider, ENDS.plus(Duration.ofMinutes(30)), ENDS.plus(Duration.ofHours(1)), EXPIRES));

		assertThat(after.status()).isEqualTo(ProviderHoldStatus.ACTIVE);
		assertThat(after.blockedUntil()).isEqualTo(after.endsAt().plus(Duration.ofMinutes(30)));
	}

	@Test
	void aNewVersionOfTheOfferSupersedesTheHoldOfTheLastAndRepeatingAVersionAnswersItsHold() {
		UUID offer = this.data.offer();
		ProviderHoldView first = MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(offer, 1, this.provider, STARTS, ENDS, EXPIRES));
		ProviderHoldView again = MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(offer, 1, this.provider, STARTS, ENDS, EXPIRES));
		assertThat(again.id()).isEqualTo(first.id());
		assertThatThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(offer, 1, this.provider, STARTS, ENDS.plusSeconds(60), EXPIRES)))
			.isInstanceOf(IllegalArgumentException.class);

		// The same time again, for version 2: the version 1 hold is released in the same transaction.
		ProviderHoldView second = MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(offer, 2, this.provider, STARTS, ENDS, EXPIRES));

		List<ProviderHoldView> all = MarketScope.call(ETHIOPIA, () -> this.holds.forOffer(offer));
		assertThat(all).extracting(ProviderHoldView::offerVersion, ProviderHoldView::status)
			.containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple(1, ProviderHoldStatus.RELEASED),
					org.assertj.core.groups.Tuple.tuple(2, ProviderHoldStatus.ACTIVE));
		assertThat(all).filteredOn(hold -> hold.offerVersion() == 1)
			.singleElement()
			.extracting(ProviderHoldView::endReason)
			.isEqualTo(HoldReleaseReason.OFFER_VERSION_SUPERSEDED.name());
		assertThat(second.status()).isEqualTo(ProviderHoldStatus.ACTIVE);
	}

	@Test
	void aReleasedHoldFreesTheTime() {
		UUID offer = this.data.offer();
		MarketScope.run(ETHIOPIA, () -> this.holds.placeForOffer(offer, 1, this.provider, STARTS, ENDS, EXPIRES));

		ProviderHoldView released = MarketScope
			.call(ETHIOPIA, () -> this.holds.releaseForOffer(offer, 1, HoldReleaseReason.OFFER_VERSION_WITHDRAWN))
			.orElseThrow();

		assertThat(released.status()).isEqualTo(ProviderHoldStatus.RELEASED);
		assertThat(released.endedAt()).isEqualTo(NOW);
		assertThat(MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(this.data.offer(), 1, this.provider, STARTS, ENDS, EXPIRES)).status())
			.isEqualTo(ProviderHoldStatus.ACTIVE);
		assertThat(MarketScope.call(ETHIOPIA,
				() -> this.holds.releaseForOffer(this.data.offer(), 1, HoldReleaseReason.OFFER_VERSION_REJECTED)))
			.isEmpty();
	}

	@Test
	void aHoldExpiresByItsTimerAndLazilyWhenItsTimerIsLate() {
		UUID offer = this.data.offer();
		ProviderHoldView hold = MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(offer, 1, this.provider, STARTS, ENDS, EXPIRES));
		List<Timer> scheduled = MarketScope.call(ETHIOPIA,
				() -> this.timers.findByTarget(TimerTarget.of(HoldLifecycle.RECORD_TYPE, hold.id())));
		assertThat(scheduled).singleElement().satisfies(timer -> {
			assertThat(timer.action()).isEqualTo(ProviderHolds.EXPIRE_ACTION);
			assertThat(timer.dueAt()).isEqualTo(EXPIRES);
			assertThat(timer.idempotencyKey()).isEqualTo("assignment.hold-expiry:" + hold.id());
		});

		// Before its expiry the timer's work leaves it ACTIVE.
		MarketScope.run(ETHIOPIA, () -> this.holds.expire(hold.id()));
		assertThat(status(hold.id())).isEqualTo(ProviderHoldStatus.ACTIVE);

		// Past its expiry, and before any timer ran, the time is free again: the next hold of the
		// provider expires it lazily under the provider's lock.
		this.clock.fixAt(EXPIRES.plusSeconds(1));
		ProviderHoldView next = MarketScope.call(ETHIOPIA, () -> this.holds.placeForOffer(this.data.offer(), 1,
				this.provider, STARTS, ENDS, EXPIRES.plus(Duration.ofHours(1))));
		assertThat(next.status()).isEqualTo(ProviderHoldStatus.ACTIVE);
		assertThat(status(hold.id())).isEqualTo(ProviderHoldStatus.EXPIRED);

		// The late timer then finds it ended and does nothing.
		MarketScope.run(ETHIOPIA, () -> this.holds.expire(hold.id()));
		assertThat(status(hold.id())).isEqualTo(ProviderHoldStatus.EXPIRED);
	}

	@Test
	void theTimersWorkExpiresAHoldWhoseTimeHasCome() {
		ProviderHoldView hold = MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(this.data.offer(), 1, this.provider, STARTS, ENDS, EXPIRES));
		this.clock.fixAt(EXPIRES);

		MarketScope.run(ETHIOPIA, () -> this.holds.expire(hold.id()));

		assertThat(status(hold.id())).isEqualTo(ProviderHoldStatus.EXPIRED);
	}

	@Test
	void aHoldNeedsAProviderOfTheMarketAndAnExpiryAhead() {
		assertThatThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(this.data.offer(), 1, UuidV7.next(), STARTS, ENDS, EXPIRES)))
			.isInstanceOf(ProviderNotFoundException.class);
		assertThatThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(this.data.offer(), 1, this.provider, STARTS, ENDS, NOW)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> MarketScope.call(ETHIOPIA,
				() -> this.holds.placeForOffer(this.data.offer(), 1, this.provider, ENDS, STARTS, EXPIRES)))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private ProviderHoldStatus status(UUID holdId) {
		return MarketScope.call(ETHIOPIA, () -> this.holds.find(holdId)).orElseThrow().status();
	}

	private NewBlock hold(UUID offerId, int version, Instant startsAt, Instant endsAt, int buffer) {
		return new NewBlock(this.provider, "HOLD", "OFFER_VERSION", offerId, version, startsAt, endsAt, buffer, "ACTIVE",
				EXPIRES);
	}

	private int activeBlocks() {
		return this.data.jdbc.sql("select count(*) from provider_time_blocks where provider_id = :id and active")
			.param("id", this.provider)
			.query(Integer.class)
			.single();
	}

}
