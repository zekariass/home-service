package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;

/**
 * Phone formats and validation per market (Design §13.2): +251 with Ethio Telecom (9) and
 * Safaricom Ethiopia (7) mobile prefixes, and +256 for Uganda. The numbers are libphonenumber's
 * own example numbers and other made-up numbers, never real people's.
 */
class PhoneNumberServiceTests {

	@Test
	void anEthioTelecomMobileNumberInNationalForm() {
		PhoneNumberView number = PhoneNumberService.parse("0911 234567", "ET");

		assertThat(number).isEqualTo(new PhoneNumberView("+251911234567", "ET", true, PhoneNumberKind.MOBILE,
				"091 123 4567", "+251 91 123 4567"));
		assertThat(number.isMobile()).isTrue();
	}

	@Test
	void aSafaricomEthiopiaMobileNumberIsAMobileNumberToo() {
		PhoneNumberView number = PhoneNumberService.parse("0712 345678", "ET");

		assertThat(number.e164()).isEqualTo("+251712345678");
		assertThat(number.kind()).isEqualTo(PhoneNumberKind.MOBILE);
		assertThat(number.inMarket()).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "+251911234567", "+251 91 123 4567", "00251911234567", "911234567", "(091) 123-4567" })
	void theSameNumberInOtherFormsHasOneE164Form(String input) {
		assertThat(PhoneNumberService.parse(input, "ET").e164()).isEqualTo("+251911234567");
	}

	@Test
	void anAddisAbabaLandlineIsValidButNotMobile() {
		PhoneNumberView number = PhoneNumberService.parse("011 111 2345", "ET");

		assertThat(number.kind()).isEqualTo(PhoneNumberKind.FIXED_LINE);
		assertThat(number.isMobile()).isFalse();
	}

	@Test
	void aForeignNumberInInternationalFormIsValidButNotInTheMarket() {
		PhoneNumberView number = PhoneNumberService.parse("+256 712 345678", "ET");

		assertThat(number.regionCode()).isEqualTo("UG");
		assertThat(number.inMarket()).isFalse();
		assertThat(number.isMobile()).isTrue();
	}

	@Test
	void ugandaHasItsOwnNationalForm() {
		PhoneNumberView number = PhoneNumberService.parse("0712 345678", "UG");

		assertThat(number.e164()).isEqualTo("+256712345678");
		assertThat(number.nationalFormat()).isEqualTo("0712 345678");
		assertThat(number.inMarket()).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "   ", "091123456", "09112345678", "0011234567", "not a number", "+999 123 456 789" })
	void invalidNumbersAreRejected(String input) {
		assertThatThrownBy(() -> PhoneNumberService.parse(input, "ET")).isInstanceOf(InvalidPhoneNumberException.class);
	}

	@Test
	void overlongInputIsRejectedWithoutParsing() {
		assertThatThrownBy(() -> PhoneNumberService.parse("0".repeat(PhoneNumberService.MAX_INPUT_LENGTH + 1), "ET"))
			.isInstanceOf(InvalidPhoneNumberException.class);
	}

	/** A phone number is personal data: it must not reach logs through an exception message. */
	@Test
	void theErrorNeverContainsTheNumber() {
		assertThatThrownBy(() -> PhoneNumberService.parse("091123456", "ET")).message().doesNotContainPattern("[0-9]");
	}

	@Test
	void theServiceParsesForTheCurrentMarket() {
		UUID uganda = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");
		MarketEntity market = mock();
		given(market.getCode()).willReturn("UG");
		MarketRepository markets = mock();
		given(markets.findById(uganda)).willReturn(Optional.of(market));
		PhoneNumberService service = new PhoneNumberService(markets);

		assertThat(MarketScope.call(uganda, () -> service.parse("0712 345678")).e164()).isEqualTo("+256712345678");
		assertThatThrownBy(() -> service.parse("0712 345678")).isInstanceOf(MarketScopeRequiredException.class);
	}

}
