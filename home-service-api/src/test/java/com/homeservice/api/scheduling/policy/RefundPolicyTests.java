package com.homeservice.api.scheduling.policy;

import static com.homeservice.api.scheduling.policy.IllustrativePolicies.ETB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.money.CurrencyMismatchException;
import com.homeservice.api.shared.money.Money;

/** The refund rules, as pure functions, with illustrative policies. */
class RefundPolicyTests {

	static final PolicyVersion VERSION = new PolicyVersion(
			new ConfigVersionRef(PolicyKind.REFUND.typeName(), "cleaning.deep", 2), "illustrative-hash");

	static final Instant NOW = Instant.parse("2030-03-09T07:00:00Z");

	static final Money PAID = Money.of("1250.00", "ETB");

	@Test
	void aCustomerCancellationRefundsWhatWasPaidLessTheCharge() {
		RefundQuote quote = refund(IllustrativePolicies.refund(), RefundCase.CUSTOMER_CANCELLATION,
				RefundBasis.ofPaid(PAID).withCharge(Money.of("625.00", "ETB")));

		assertThat(quote.rule()).isEqualTo(RefundRuleType.PAID_MINUS_CHARGE);
		assertThat(quote.refund().amount().toPlainString()).isEqualTo("625.00");
		assertThat(quote.retained()).isEqualTo(Money.of("625.00", "ETB"));
		assertThat(quote.policy()).isEqualTo(VERSION);
		assertThat(quote.evaluatedAt()).isEqualTo(NOW);
	}

	@Test
	void aChargeLargerThanWhatWasPaidRefundsNothing() {
		RefundQuote quote = refund(IllustrativePolicies.refund(), RefundCase.CUSTOMER_CANCELLATION,
				RefundBasis.ofPaid(Money.of("100.00", "ETB")).withCharge(Money.of("150.00", "ETB")));

		assertThat(quote.refund()).isEqualTo(Money.zero("ETB"));
		assertThat(quote.retained()).isEqualTo(Money.of("100.00", "ETB"));
	}

	@Test
	void noProviderAssignedRefundsEverything() {
		RefundQuote quote = refund(IllustrativePolicies.refund(), RefundCase.NO_PROVIDER_ASSIGNED,
				RefundBasis.ofPaid(PAID));

		assertThat(quote.rule()).isEqualTo(RefundRuleType.FULL);
		assertThat(quote.refund()).isEqualTo(PAID);
		assertThat(quote.retained()).isEqualTo(Money.zero("ETB"));
	}

	@Test
	void aCoverGapIsRefundedProRataAndRoundedOnce() {
		// 3 of 26 working days of ETB 12,000.00 is 1384.615384..., rounded half up.
		RefundQuote quote = refund(IllustrativePolicies.refund(), RefundCase.PLACEMENT_COVER_GAP,
				RefundBasis.ofPaid(Money.of("12000.00", "ETB")).withCoverGap(3, 26));

		assertThat(quote.rule()).isEqualTo(RefundRuleType.PRO_RATA);
		assertThat(quote.refund().amount().toPlainString()).isEqualTo("1384.62");
		assertThat(quote.retained()).isEqualTo(Money.of("10615.38", "ETB"));
	}

	@Test
	void aProRataRefundNeedsTheCoverGap() {
		assertThatIllegalArgumentException().isThrownBy(() -> refund(IllustrativePolicies.refund(),
				RefundCase.PLACEMENT_COVER_GAP, RefundBasis.ofPaid(PAID)));
	}

	@Test
	void percentageAndNoneRules() {
		RefundPolicy percentage = customerCancellation("{\"rule\": \"PERCENTAGE_OF_PAID\", \"percent\": \"33.3333\"}",
				"0.01");
		RefundPolicy none = customerCancellation("{\"rule\": \"NONE\"}", "0.01");

		assertThat(refund(percentage, RefundCase.CUSTOMER_CANCELLATION, RefundBasis.ofPaid(Money.of("100.00", "ETB")))
			.refund()).isEqualTo(Money.of("33.33", "ETB"));
		assertThat(refund(none, RefundCase.CUSTOMER_CANCELLATION, RefundBasis.ofPaid(PAID)).refund())
			.isEqualTo(Money.zero("ETB"));
	}

	// --- Must-fix M1: a refund never exceeds what was paid, whatever the rounding ---

	@Test
	void aPercentageRefundRoundedToACoarseStepNeverExceedsWhatWasPaid() {
		// 100% of ETB 12.50 rounded half up to whole birr would be ETB 13.00.
		RefundPolicy wholeBirr = customerCancellation("{\"rule\": \"PERCENTAGE_OF_PAID\", \"percent\": \"100\"}",
				"1");

		RefundQuote quote = refund(wholeBirr, RefundCase.CUSTOMER_CANCELLATION,
				RefundBasis.ofPaid(Money.of("12.50", "ETB")));

		assertThat(quote.refund().amount().toPlainString()).isEqualTo("12.50");
		assertThat(quote.retained().amount().toPlainString()).isEqualTo("0.00");
	}

	@Test
	void aProRataRefundRoundedToACoarseStepNeverExceedsWhatWasPaid() {
		RefundPolicy wholeBirr = PolicyContent.refund(IllustrativePolicies.content(IllustrativePolicies.REFUND_JSON
			.replace("\"increment\": \"0.01\"", "\"increment\": \"1\"")), "test");

		RefundQuote all = refund(wholeBirr, RefundCase.PLACEMENT_COVER_GAP,
				RefundBasis.ofPaid(Money.of("12.50", "ETB")).withCoverGap(26, 26));
		RefundQuote most = refund(wholeBirr, RefundCase.PLACEMENT_COVER_GAP,
				RefundBasis.ofPaid(Money.of("12.50", "ETB")).withCoverGap(25, 26));

		assertThat(all.refund()).isEqualTo(Money.of("12.50", "ETB"));
		assertThat(all.retained()).isEqualTo(Money.zero("ETB"));
		// 12.50 x 25 / 26 = 12.019..., rounded half up to whole birr: 12.00, below the bound.
		assertThat(most.refund().amount().toPlainString()).isEqualTo("12.00");
		assertThat(most.retained().amount().toPlainString()).isEqualTo("0.50");
	}

	@Test
	void aRefundQuoteRefusesARefundOutsideZeroToPaid() {
		Money paid = Money.of("12.50", "ETB");

		assertThatIllegalArgumentException().isThrownBy(() -> new RefundQuote(VERSION, NOW,
				RefundCase.CUSTOMER_CANCELLATION, RefundRuleType.FULL, paid, Money.of("13.00", "ETB"),
				Money.of("-0.50", "ETB")));
		assertThatIllegalArgumentException().isThrownBy(() -> new RefundQuote(VERSION, NOW,
				RefundCase.CUSTOMER_CANCELLATION, RefundRuleType.NONE, paid, Money.of("-1.00", "ETB"),
				Money.of("13.50", "ETB")));
		assertThatIllegalArgumentException().isThrownBy(() -> new RefundQuote(VERSION, NOW,
				RefundCase.CUSTOMER_CANCELLATION, RefundRuleType.FULL, paid, Money.of("12.00", "ETB"),
				Money.of("1.00", "ETB")));
	}

	@Test
	void anAmountWithMoreDecimalPlacesThanTheCurrencyIsRefused() {
		assertThatIllegalArgumentException().isThrownBy(() -> refund(IllustrativePolicies.refund(),
				RefundCase.NO_PROVIDER_ASSIGNED, RefundBasis.ofPaid(Money.of("12.505", "ETB"))));
		assertThatIllegalArgumentException().isThrownBy(() -> refund(IllustrativePolicies.refund(),
				RefundCase.CUSTOMER_CANCELLATION, RefundBasis.ofPaid(PAID).withCharge(Money.of("1.001", "ETB"))));
	}

	private static RefundPolicy customerCancellation(String rule, String increment) {
		return PolicyContent.refund(IllustrativePolicies.content(IllustrativePolicies.REFUND_JSON
			.replace("{\"rule\": \"PAID_MINUS_CHARGE\"}", rule)
			.replace("\"increment\": \"0.01\"", "\"increment\": \"" + increment + "\"")), "test");
	}

	@Test
	void anAmountInAnotherCurrencyIsRefused() {
		assertThatExceptionOfType(CurrencyMismatchException.class).isThrownBy(() -> refund(
				IllustrativePolicies.refund(), RefundCase.NO_PROVIDER_ASSIGNED,
				RefundBasis.ofPaid(Money.of("85000", "UGX"))));
		assertThatExceptionOfType(CurrencyMismatchException.class)
			.isThrownBy(() -> RefundBasis.ofPaid(PAID).withCharge(Money.of("1", "UGX")));
	}

	@Test
	void aCoverGapMustFitThePeriod() {
		assertThatIllegalArgumentException().isThrownBy(() -> RefundBasis.ofPaid(PAID).withCoverGap(27, 26));
		assertThatIllegalArgumentException().isThrownBy(() -> RefundBasis.ofPaid(PAID).withCoverGap(0, 0));
	}

	private static RefundQuote refund(RefundPolicy policy, RefundCase refundCase, RefundBasis basis) {
		return policy.evaluate(VERSION, refundCase, basis, NOW, ETB);
	}

}
