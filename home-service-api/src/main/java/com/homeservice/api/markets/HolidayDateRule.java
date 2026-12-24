package com.homeservice.api.markets;

/** How a public holiday's date is found each year. */
public enum HolidayDateRule {

	/** The same Gregorian month and day every year, for example 1 May. */
	GREGORIAN_FIXED,

	/**
	 * The same Ethiopian-calendar month and day every year, for example Meskerem 1, converted with
	 * {@link com.homeservice.api.shared.calendar.EthiopianDate}.
	 */
	ETHIOPIAN_FIXED,

	/**
	 * Dates that move or are announced each year (Orthodox Easter, the Islamic holidays).
	 * Administrators enter them; nothing guesses them.
	 */
	ANNOUNCED

}
