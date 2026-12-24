package com.homeservice.api.markets;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: phone number formats and validation per market (Design §13.1, §13.2), with
 * Google's libphonenumber and its numbering-plan metadata. A market's code is its numbering-plan
 * region: {@code ET} is +251, with Ethio Telecom (9) and Safaricom Ethiopia (7) mobile prefixes;
 * {@code UG} is +256.
 * <p>
 * Numbers are accepted in the market's national form ({@code 0911 234567}) or in international
 * form for any country ({@code +256 712 345678}); {@link PhoneNumberView#inMarket()} tells them
 * apart. Which numbers a feature accepts (for example only the market's own mobile numbers for
 * OTP sign-in) is the calling feature's rule, not this service's.
 */
@Service
public class PhoneNumberService {

	/** Longer input is not a phone number; refusing it early bounds the parser's work. */
	static final int MAX_INPUT_LENGTH = 64;

	private static final PhoneNumberUtil PHONE_NUMBERS = PhoneNumberUtil.getInstance();

	private final MarketRepository markets;

	PhoneNumberService(MarketRepository markets) {
		this.markets = markets;
	}

	/**
	 * Parses and validates a phone number for the current market.
	 * @throws InvalidPhoneNumberException if it is not a valid number
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current market
	 */
	@Transactional(readOnly = true)
	public PhoneNumberView parse(String input) {
		String marketCode = markets.findById(MarketScope.require()).orElseThrow().getCode();
		return parse(input, marketCode);
	}

	/**
	 * Parses and validates a phone number for the market with this code.
	 * @throws InvalidPhoneNumberException if it is not a valid number
	 */
	public static PhoneNumberView parse(String input, String marketCode) {
		if (input.isBlank() || input.length() > MAX_INPUT_LENGTH) {
			throw new InvalidPhoneNumberException();
		}
		PhoneNumber number;
		try {
			number = PHONE_NUMBERS.parse(input, marketCode);
		}
		catch (NumberParseException ex) {
			throw new InvalidPhoneNumberException();
		}
		if (!PHONE_NUMBERS.isValidNumber(number)) {
			throw new InvalidPhoneNumberException();
		}
		String region = PHONE_NUMBERS.getRegionCodeForNumber(number);
		return new PhoneNumberView(PHONE_NUMBERS.format(number, PhoneNumberFormat.E164), region,
				marketCode.equals(region), kindOf(PHONE_NUMBERS.getNumberType(number)),
				PHONE_NUMBERS.format(number, PhoneNumberFormat.NATIONAL),
				PHONE_NUMBERS.format(number, PhoneNumberFormat.INTERNATIONAL));
	}

	private static PhoneNumberKind kindOf(PhoneNumberUtil.PhoneNumberType type) {
		return switch (type) {
			case MOBILE -> PhoneNumberKind.MOBILE;
			case FIXED_LINE -> PhoneNumberKind.FIXED_LINE;
			case FIXED_LINE_OR_MOBILE -> PhoneNumberKind.FIXED_LINE_OR_MOBILE;
			default -> PhoneNumberKind.OTHER;
		};
	}

}
