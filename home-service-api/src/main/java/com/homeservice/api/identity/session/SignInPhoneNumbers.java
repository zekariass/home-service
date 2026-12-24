package com.homeservice.api.identity.session;

import org.springframework.stereotype.Component;

import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.markets.InvalidPhoneNumberException;
import com.homeservice.api.markets.PhoneNumberService;
import com.homeservice.api.markets.PhoneNumberView;

/**
 * The phone numbers that may sign in: valid by the market's numbering plan (markets'
 * {@link PhoneNumberService}), of a kind that can receive the code, and, if so configured, of the
 * market's own country. Accepted numbers are normalised to E.164, so one phone is one account.
 * <p>
 * OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 7). The accepted
 * kinds and foreign numbers are illustrative settings in {@code home-service.identity.sign-in-phones}.
 */
@Component
class SignInPhoneNumbers {

	private final PhoneNumberService phoneNumbers;

	private final IdentityProperties.SignInPhones settings;

	SignInPhoneNumbers(PhoneNumberService phoneNumbers, IdentityProperties properties) {
		this.phoneNumbers = phoneNumbers;
		this.settings = properties.signInPhones();
	}

	/**
	 * The E.164 form of a number that may sign in in the current market.
	 * @throws InvalidPhoneNumberException (400) if it is not a valid phone number
	 * @throws PhoneNumberNotAcceptedException (400) if it may not sign in
	 */
	String accept(String input) {
		return accept(phoneNumbers.parse(input), settings);
	}

	static String accept(PhoneNumberView number, IdentityProperties.SignInPhones settings) {
		if (!settings.acceptedKinds().contains(number.kind())
				|| (!number.inMarket() && !settings.acceptOtherCountries())) {
			throw new PhoneNumberNotAcceptedException();
		}
		return number.e164();
	}

}
