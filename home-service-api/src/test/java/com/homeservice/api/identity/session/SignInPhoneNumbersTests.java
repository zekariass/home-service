package com.homeservice.api.identity.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.homeservice.api.identity.config.IdentityProperties.SignInPhones;
import com.homeservice.api.markets.PhoneNumberKind;
import com.homeservice.api.markets.PhoneNumberService;

/** Only numbers of the accepted kinds, and of the market's country unless others are allowed, sign in. */
class SignInPhoneNumbersTests {

	static final SignInPhones MOBILE_ANYWHERE = new SignInPhones(
			Set.of(PhoneNumberKind.MOBILE, PhoneNumberKind.FIXED_LINE_OR_MOBILE), true);

	static final SignInPhones MOBILE_IN_MARKET = new SignInPhones(Set.of(PhoneNumberKind.MOBILE), false);

	@Test
	void anAcceptedNumberIsNormalisedToE164() {
		assertThat(SignInPhoneNumbers.accept(PhoneNumberService.parse("0900 000 101", "ET"), MOBILE_ANYWHERE))
			.isEqualTo("+251900000101");
	}

	@Test
	void aLineThatCannotReceiveTheCodeIsRefused() {
		assertThatExceptionOfType(PhoneNumberNotAcceptedException.class).isThrownBy(
				() -> SignInPhoneNumbers.accept(PhoneNumberService.parse("+251111000101", "ET"), MOBILE_ANYWHERE));
	}

	@Test
	void anotherCountrysNumberSignsInOnlyWhenAllowed() {
		assertThat(SignInPhoneNumbers.accept(PhoneNumberService.parse("+256712000101", "ET"), MOBILE_ANYWHERE))
			.isEqualTo("+256712000101");
		assertThatExceptionOfType(PhoneNumberNotAcceptedException.class).isThrownBy(
				() -> SignInPhoneNumbers.accept(PhoneNumberService.parse("+256712000101", "ET"), MOBILE_IN_MARKET));
		assertThat(SignInPhoneNumbers.accept(PhoneNumberService.parse("+251900000101", "ET"), MOBILE_IN_MARKET))
			.isEqualTo("+251900000101");
	}

	@Test
	void theAcceptedKindsMustBeNamed() {
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new SignInPhones(Set.of(), true));
	}

}
