package com.homeservice.api.communications.template;

/** How a market's notifications show dates and times. */
public enum CalendarDisplay {

	/** Gregorian dates and the international clock, formatted for the language by ICU (CLDR data). */
	INTERNATIONAL,

	/**
	 * Ethiopia (Design §13.2): the Ethiopian date with the Gregorian date alongside, and the
	 * international time with the Ethiopian local time alongside, so neither can be misread.
	 */
	ETHIOPIAN_WITH_INTERNATIONAL

}
