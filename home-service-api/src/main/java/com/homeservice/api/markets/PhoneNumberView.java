package com.homeservice.api.markets;

/**
 * A valid phone number.
 *
 * @param e164 E.164 form, the form to store and to send SMS to, for example {@code +251911234567}
 * @param regionCode ISO 3166-1 alpha-2 code of the number's country, for example {@code ET}
 * @param inMarket whether the number belongs to the market it was parsed for
 * @param kind mobile, fixed line and so on
 * @param nationalFormat for display in the number's own country, for example {@code 091 123 4567}
 * @param internationalFormat for display elsewhere, for example {@code +251 91 123 4567}
 */
public record PhoneNumberView(String e164, String regionCode, boolean inMarket, PhoneNumberKind kind,
		String nationalFormat, String internationalFormat) {

	/** Whether the number can receive SMS (OTP sign-in, Design §13.2): a mobile number. */
	public boolean isMobile() {
		return kind == PhoneNumberKind.MOBILE || kind == PhoneNumberKind.FIXED_LINE_OR_MOBILE;
	}

}
