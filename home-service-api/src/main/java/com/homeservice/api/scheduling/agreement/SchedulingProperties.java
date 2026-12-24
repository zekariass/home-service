package com.homeservice.api.scheduling.agreement;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of agreements and scheduling, {@code home-service.scheduling.*} in
 * {@code application.yaml}. There are no defaults in code: every value is configuration, and the
 * API refuses to start without it.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, open questions 1, 3, 4, 5 and 6): the values configured today
 * are illustrative. The horizon, the lock window, the default holiday rule, the maximum pause and
 * the response windows are business rules that the design leaves open (Design §15.7 says "for
 * example 4 to 8 weeks"; §4.1 "a configurable maximum pause"). Only the refresh interval is an
 * engineering setting.
 *
 * @param horizon how far ahead of now occurrences are generated (Design §15.7, rolling generation)
 * @param horizonRefreshInterval how often the horizon moves on (an engineering setting)
 * @param lockWindow occurrences starting within this time of now are locked: a plan change leaves
 * them alone, and takes effect only for slots after it
 * @param defaultHolidayRule the holiday rule of an agreement created without one
 * @param holidayMoveReach how many days after a holiday {@link HolidayRule#MOVE_TO_NEXT_FREE_DAY}
 * looks for a free day, in whole days (OPEN-QUESTION https://github.com/zekariass/home-service/pull/31,
 * owner question 2)
 * @param maximumPause the longest pause of a plan, in whole days
 * @param responseWindow how long a change request waits for a decision (never past its
 * occurrence's start)
 * @param extensionResponseWindow how long an extension waits for the customer's decision
 */
@ConfigurationProperties("home-service.scheduling")
record SchedulingProperties(Duration horizon, Duration horizonRefreshInterval, Duration lockWindow,
		HolidayRule defaultHolidayRule, Duration holidayMoveReach, Duration maximumPause, Duration responseWindow,
		Duration extensionResponseWindow) {

	SchedulingProperties {
		positive(horizon, "horizon");
		positive(horizonRefreshInterval, "horizon-refresh-interval");
		Objects.requireNonNull(lockWindow, "home-service.scheduling.lock-window");
		if (lockWindow.isNegative()) {
			throw new IllegalArgumentException("home-service.scheduling.lock-window must not be negative");
		}
		if (lockWindow.compareTo(horizon) >= 0) {
			throw new IllegalArgumentException(
					"home-service.scheduling.lock-window must be shorter than the horizon, or a plan change could never take effect");
		}
		Objects.requireNonNull(defaultHolidayRule, "home-service.scheduling.default-holiday-rule");
		wholeDays(holidayMoveReach, "holiday-move-reach");
		wholeDays(maximumPause, "maximum-pause");
		positive(responseWindow, "response-window");
		positive(extensionResponseWindow, "extension-response-window");
	}

	/** {@link #holidayMoveReach} in days. */
	int holidayMoveDays() {
		return Math.toIntExact(this.holidayMoveReach.toDays());
	}

	private static void wholeDays(Duration value, String name) {
		positive(value, name);
		if (value.toDays() < 1 || !value.equals(Duration.ofDays(value.toDays()))) {
			throw new IllegalArgumentException("home-service.scheduling." + name + " must be whole days");
		}
		if (value.toDays() > 366) {
			throw new IllegalArgumentException("home-service.scheduling." + name + " must be at most 366 days");
		}
	}

	private static void positive(Duration value, String name) {
		Objects.requireNonNull(value, "home-service.scheduling." + name);
		if (!value.isPositive()) {
			throw new IllegalArgumentException("home-service.scheduling." + name + " must be positive");
		}
	}

}
