package com.homeservice.api.shared.time;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.Nullable;

/**
 * A UTC {@link Clock} that tests can stop and move. It follows the system clock until
 * {@link #fixAt} is called, then stays at that instant until {@link #advance} moves it or
 * {@link #useSystemTime} releases it.
 * <p>
 * Integration tests get it as the primary {@code Clock} bean ({@link TestClockConfiguration}),
 * so every class that injects the clock, including entity timestamps, sees the test's time.
 * Because all integration tests share one application context, a test that fixes the time
 * releases it afterwards:
 *
 * <pre>{@code
 * @Autowired TestClock clock;
 *
 * @AfterEach
 * void releaseClock() {
 *     clock.useSystemTime();
 * }
 * }</pre>
 *
 * Unit tests construct one directly.
 */
public final class TestClock extends Clock {

	private final AtomicReference<@Nullable Instant> fixed = new AtomicReference<>();

	/** Stops the clock at {@code instant}. */
	public TestClock fixAt(Instant instant) {
		fixed.set(instant);
		return this;
	}

	/**
	 * Moves a stopped clock forward (or back, with a negative duration).
	 * @throws IllegalStateException if the clock is following system time
	 */
	public TestClock advance(Duration duration) {
		fixed.updateAndGet(current -> {
			if (current == null) {
				throw new IllegalStateException("Fix the clock before advancing it");
			}
			return current.plus(duration);
		});
		return this;
	}

	/** Follows the system clock again. */
	public TestClock useSystemTime() {
		fixed.set(null);
		return this;
	}

	@Override
	public Instant instant() {
		Instant instant = fixed.get();
		return (instant != null) ? instant : Clock.systemUTC().instant();
	}

	@Override
	public ZoneId getZone() {
		return ZoneOffset.UTC;
	}

	/** Always UTC: the application stores and computes instants in UTC. */
	@Override
	public Clock withZone(ZoneId zone) {
		throw new UnsupportedOperationException("The application clock is always UTC");
	}

}
