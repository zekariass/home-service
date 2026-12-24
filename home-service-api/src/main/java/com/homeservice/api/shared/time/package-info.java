/**
 * Time (Design §15.5), published to every module as the {@code time} named interface.
 * <p>
 * The application has one {@link java.time.Clock} bean, in UTC. Every class that needs the current
 * time injects it and calls {@code Instant.now(clock)} (or {@code clock.instant()}). Calling
 * {@code Instant.now()}, {@code LocalDateTime.now()}, {@code System.currentTimeMillis()} and
 * similar directly is forbidden, and {@code ClockUsageTests} fails the build if production code
 * does, because tests could not control the time.
 * <p>
 * Instants are stored in UTC; the IANA time zone of the place they concern (a market, a city, a
 * service location) is stored alongside, and local times are derived from both. Tests fix or
 * advance time with the test-only {@code TestClock}, which integration tests get as the primary
 * {@code Clock} bean.
 */
@NamedInterface("time")
@NullMarked
package com.homeservice.api.shared.time;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
