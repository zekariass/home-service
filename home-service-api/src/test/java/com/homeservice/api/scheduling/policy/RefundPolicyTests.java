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
		RefundPolicy policy = PolicyContent.refund(IllustrativePolicies.content(IllustrativePolicies.REFUND_JSON
			.replace("{\"rule\": \"FULL\"}", "{\"rule\": \"PERCENTAGE_OF_PAID\", \"percent\": \"33.3333\"}")
			.replace("{\"rule\": \"PAID_MINUS_CHARGE\"}", "{\"rule\": \"NONE\"}")), "test");

		assertThat(refund(policy, RefundCase.NO_PROVIDER_ASSIGNED, RefundBasis.ofPaid(Money.of("100.00", "ETB")))
			.refund()).isEqualTo(Money.of("33.33", "ETB"));
		assertThat(refund(policy, RefundCase.CUSTOMER_CANCELLATION, RefundBasis.ofPaid(PAID)).refund())
			.isEqualTo(Money.zero("ETB"));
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
