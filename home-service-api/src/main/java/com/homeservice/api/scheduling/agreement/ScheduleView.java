package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One version of an agreement's schedule.
 *
 * @param id the schedule's ID
 * @param number its version number within the agreement, from 1
 * @param rule the recurrence rule
 * @param effectiveFrom from when slots come from this version, or {@code null} while it is only
 * proposed by a scope change
 * @param effectiveUntil until when (exclusive), or {@code null} while it is the latest
 */
public record ScheduleView(UUID id, int number, ScheduleRule rule, @Nullable Instant effectiveFrom,
		@Nullable Instant effectiveUntil) {

}
