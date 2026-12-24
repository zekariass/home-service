package com.homeservice.api.scheduling.agreement;

/**
 * What generation does with a recurring slot that falls on one of the market's public holidays
 * (Design §13.2: holidays are "configurable for availability and surcharges"). Set per agreement;
 * the one-time order's single occurrence is kept on the date the customer chose, and only marked.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, open question 1; Design §13.2 leaves it open): which rule
 * applies to which service, and who chooses it. Until the catalogue (P0.21) carries it per
 * service, the booking module passes one or the illustrative default
 * {@code home-service.scheduling.default-holiday-rule} applies.
 */
public enum HolidayRule {

	/** The occurrence happens on the holiday, marked {@code onPublicHoliday} (for surcharges). */
	KEEP,

	/** No occurrence for the slot. */
	SKIP,

	/**
	 * The occurrence moves to the next day, at the same local time, that is not a public holiday,
	 * not paused, not a day the schedule already has a slot on, and not after the schedule's end,
	 * searching at most six days ahead. When there is no such day the slot is skipped.
	 */
	MOVE_TO_NEXT_FREE_DAY

}
