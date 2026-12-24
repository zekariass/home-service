package com.homeservice.api.markets;

/** What kind of line a phone number is, from libphonenumber's numbering-plan metadata. */
public enum PhoneNumberKind {

	MOBILE,

	FIXED_LINE,

	/** The numbering plan does not tell mobile and fixed-line numbers apart. */
	FIXED_LINE_OR_MOBILE,

	/** Toll-free, premium-rate, VoIP, pager and other kinds. */
	OTHER

}
