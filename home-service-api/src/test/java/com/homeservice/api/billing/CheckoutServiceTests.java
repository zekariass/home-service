package com.homeservice.api.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The pieces of the checkout that need no database. */
class CheckoutServiceTests {

	@Test
	void aPromptedNumberKeepsOnlyItsLastTwoDigits() {
		assertThat(CheckoutService.mask("+251900000301")).isEqualTo("+**********01");
		assertThat(CheckoutService.mask("+256700000042")).isEqualTo("+**********42");
	}

	@Test
	void aPaymentLinkTokenHas256RandomBitsInBase64Url() {
		Set<String> tokens = new HashSet<>();
		for (int i = 0; i < 1000; i++) {
			String token = PaymentLinkService.newToken();
			assertThat(token).hasSize(43).matches(PaymentLinkService.TOKEN).matches("[A-Za-z0-9_-]+");
			tokens.add(token);
		}
		assertThat(tokens).hasSize(1000);
	}

}
