package com.homeservice.api.promotions;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceKind;
import com.homeservice.api.billing.InvoiceLineView;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.promotions.DiscountRules.Discount;
import com.homeservice.api.promotions.DiscountRules.OtherDiscount;
import com.homeservice.api.promotions.DiscountRules.Outcome;
import com.homeservice.api.promotions.DiscountRules.Refused;
import com.homeservice.api.promotions.DiscountRules.Settings;
import com.homeservice.api.promotions.DiscountRules.Terms;
import com.homeservice.api.promotions.persistence.PromotionCounters.LineShare;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.entry;

/**
 * The discount calculation of promotions.yaml STACKING AND AMOUNTS. The currency is a test code with
 * two decimals; every amount is illustrative.
 */
class DiscountRulesTests {

	private static final String CODE = "XTS";

	private static final CurrencyDefinition CURRENCY = new CurrencyDefinition(CODE, 2);

	private static final Settings SETTINGS = new Settings(money("1.00"), RoundingMode.DOWN, CURRENCY);

	@Test
	void aPercentageIsTakenOfTheEligibleLinesOnlyAndRoundedWithTheMarketsRounding() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "333.33"),
				line(2, InvoiceItem.LATE_CANCELLATION_FEE, "100.00"));

		Discount discount = discount(DiscountRules.calculate(invoice, percent("10", null), List.of(), SETTINGS));

		// 10% of 333.33 is 33.333, rounded DOWN to the minor unit.
		assertThat(discount.amount()).isEqualTo(money("33.33"));
		assertThat(discount.cappedBy()).isNull();
		assertThat(DiscountRules.byLine(discount.shares())).containsOnly(entry(1, new BigDecimal("33.33")));

		Discount up = discount(DiscountRules.calculate(invoice, percent("10", null), List.of(),
				new Settings(money("1.00"), RoundingMode.UP, CURRENCY)));
		assertThat(up.amount()).isEqualTo(money("33.34"));
	}

	@Test
	void aPercentageIsCappedAtTheMaximumDiscount() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "1000.00"));

		Discount discount = discount(
				DiscountRules.calculate(invoice, percent("50", money("120.00")), List.of(), SETTINGS));

		assertThat(discount.amount()).isEqualTo(money("120.00"));
		assertThat(discount.cappedBy()).isEqualTo(DiscountCap.MAXIMUM_DISCOUNT);
	}

	@Test
	void aFixedAmountIsCappedAtTheEligibleBase() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "80.00"),
				line(2, InvoiceItem.LATE_CANCELLATION_FEE, "500.00"));

		Discount discount = discount(DiscountRules.calculate(invoice, fixed("200.00"), List.of(), SETTINGS));

		assertThat(discount.amount()).isEqualTo(money("80.00"));
		assertThat(discount.cappedBy()).isEqualTo(DiscountCap.ELIGIBLE_BASE);
	}

	@Test
	void theDiscountsTogetherLeaveTheMinimumAmountToPay() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "100.00"));

		Discount alone = discount(DiscountRules.calculate(invoice, fixed("100.00"), List.of(), SETTINGS));
		assertThat(alone.amount()).isEqualTo(money("99.00"));
		assertThat(alone.cappedBy()).isEqualTo(DiscountCap.MINIMUM_AMOUNT_TO_PAY);

		OtherDiscount held = new OtherDiscount(money("60.00"), false, List.of(new LineShare(1, new BigDecimal("60.00"))));
		Discount second = discount(DiscountRules.calculate(invoice, fixed("100.00"), List.of(held), SETTINGS));
		assertThat(second.amount()).isEqualTo(money("39.00"));
	}

	@Test
	void nothingIsLeftToDiscountWhenTheFloorIsReached() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "100.00"));
		OtherDiscount held = new OtherDiscount(money("99.00"), false, List.of(new LineShare(1, new BigDecimal("99.00"))));

		assertThat(DiscountRules.calculate(invoice, fixed("5.00"), List.of(held), SETTINGS))
			.isEqualTo(new Refused(PromotionInvalidInputException.NOTHING_TO_DISCOUNT));
	}

	@Test
	void anInvoiceWithoutAnEligibleLineHasNothingToDiscount() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.LATE_CANCELLATION_FEE, "100.00"));

		assertThat(DiscountRules.calculate(invoice, percent("10", null), List.of(), SETTINGS))
			.isEqualTo(new Refused(PromotionInvalidInputException.NOTHING_TO_DISCOUNT));
	}

	@Test
	void theMinimumSpendIsJudgedOnTheEligibleLines() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "99.99"),
				line(2, InvoiceItem.LATE_CANCELLATION_FEE, "100.00"));
		Terms terms = new Terms(DiscountType.PERCENTAGE, new BigDecimal("10"), null, null, money("100.00"),
				Set.of(DiscountableItem.VISIT));

		assertThat(DiscountRules.calculate(invoice, terms, List.of(), SETTINGS))
			.isEqualTo(new Refused(PromotionInvalidInputException.MINIMUM_SPEND_NOT_MET));

		InvoiceView enough = invoice(money("0"), line(1, InvoiceItem.VISIT, "100.00"));
		assertThat(DiscountRules.calculate(enough, terms, List.of(), SETTINGS)).isInstanceOf(Discount.class);
	}

	@Test
	void theMinimumSpendIsJudgedBeforeAnyDiscountButAfterOtherCreditNotes() {
		Terms terms = new Terms(DiscountType.PERCENTAGE, new BigDecimal("10"), null, null, money("350.00"),
				Set.of(DiscountableItem.VISIT));
		// 400 of VISIT with a 100 discount APPLIED: before any discount the base is 400.
		InvoiceView discounted = invoice(money("100.00"), line(1, InvoiceItem.VISIT, "400.00"));
		OtherDiscount applied = new OtherDiscount(money("100.00"), true,
				List.of(new LineShare(1, new BigDecimal("100.00"))));
		assertThat(DiscountRules.calculate(discounted, terms, List.of(applied), SETTINGS)).isInstanceOf(Discount.class);

		// 400 of VISIT with a 100 goodwill credit note: the base before any discount is 300.
		InvoiceView credited = invoice(money("100.00"), line(1, InvoiceItem.VISIT, "400.00"));
		assertThat(DiscountRules.calculate(credited, terms, List.of(), SETTINGS))
			.isEqualTo(new Refused(PromotionInvalidInputException.MINIMUM_SPEND_NOT_MET));
	}

	@Test
	void otherCreditNotesAndDiscountSharesComeOffTheBase() {
		// 400 of VISIT; another discount APPLIED with 100 on it (its credit note is in credited),
		// and a further 50 credit note that is no discount.
		InvoiceView invoice = invoice(money("150.00"), line(1, InvoiceItem.VISIT, "400.00"));
		OtherDiscount applied = new OtherDiscount(money("100.00"), true,
				List.of(new LineShare(1, new BigDecimal("100.00"))));

		Discount discount = discount(
				DiscountRules.calculate(invoice, percent("10", null), List.of(applied), SETTINGS));

		// base = 400 - 100 (the other discount's share) - 50 (credited elsewhere) = 250.
		assertThat(discount.amount()).isEqualTo(money("25.00"));
	}

	@Test
	void theSplitFollowsWhatEachLineHasLeftWithTheRemainderOnTheLastLine() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "100.00"),
				line(2, InvoiceItem.OVERTIME, "100.00"), line(3, InvoiceItem.EXTENSION, "100.00"));
		Terms terms = new Terms(DiscountType.FIXED_AMOUNT, null, null, money("100.00"), null,
				Set.of(DiscountableItem.VISIT, DiscountableItem.OVERTIME, DiscountableItem.EXTENSION));

		Discount discount = discount(DiscountRules.calculate(invoice, terms, List.of(), SETTINGS));

		assertThat(DiscountRules.byLine(discount.shares())).containsOnly(entry(1, new BigDecimal("33.33")),
				entry(2, new BigDecimal("33.33")), entry(3, new BigDecimal("33.34")));
	}

	@Test
	void theRemainderSpillsBackwardsWhenTheLastLineHasTooLittleLeft() {
		List<InvoiceLineView> lines = List.of(line(1, InvoiceItem.VISIT, "0.02"), line(2, InvoiceItem.VISIT, "0.01"));

		List<LineShare> shares = DiscountRules.split(money("0.03"), lines,
				List.of(money("0.02"), money("0.01")), CURRENCY);

		assertThat(DiscountRules.byLine(shares)).containsOnly(entry(1, new BigDecimal("0.02")),
				entry(2, new BigDecimal("0.01")));
		assertThatIllegalArgumentException().isThrownBy(() -> DiscountRules.split(money("0.04"), lines,
				List.of(money("0.02"), money("0.01")), CURRENCY));
	}

	// --- Service credit (applyMyServiceCredit) ---

	@Test
	void creditIsTheLowestOfWhatIsAvailableWhatWasAskedForAndTheBase() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "300.00"));

		Discount available = discount(DiscountRules.calculateCredit(invoice, List.of(), SETTINGS, money("120.00"), null));
		assertThat(available.amount()).isEqualTo(money("120.00"));
		assertThat(available.cappedBy()).isEqualTo(DiscountCap.AVAILABLE_CREDIT);

		Discount asked = discount(
				DiscountRules.calculateCredit(invoice, List.of(), SETTINGS, money("120.00"), money("50.00")));
		assertThat(asked.amount()).isEqualTo(money("50.00"));
		assertThat(asked.cappedBy()).isEqualTo(DiscountCap.REQUESTED_AMOUNT);

		Discount floor = discount(DiscountRules.calculateCredit(invoice, List.of(), SETTINGS, money("900.00"), null));
		assertThat(floor.amount()).isEqualTo(money("299.00"));
		assertThat(floor.cappedBy()).isEqualTo(DiscountCap.MINIMUM_AMOUNT_TO_PAY);
	}

	@Test
	void creditTakesFromEveryDiscountableItemButNeverAFeeOrADamageRecovery() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "100.00"),
				line(2, InvoiceItem.MONTHLY_FEE, "100.00"), line(3, InvoiceItem.OVERTIME, "100.00"),
				line(4, InvoiceItem.EXTENSION, "100.00"), line(5, InvoiceItem.LATE_CANCELLATION_FEE, "500.00"),
				line(6, InvoiceItem.DAMAGE_RECOVERY, "500.00"));

		Discount discount = discount(DiscountRules.calculateCredit(invoice, List.of(), SETTINGS, money("5000.00"), null));

		assertThat(discount.amount()).isEqualTo(money("400.00"));
		assertThat(discount.cappedBy()).isEqualTo(DiscountCap.ELIGIBLE_BASE);
		assertThat(DiscountRules.byLine(discount.shares())).containsOnlyKeys(1, 2, 3, 4);
		InvoiceView feeOnly = invoice(money("0"), line(1, InvoiceItem.LATE_CANCELLATION_FEE, "100.00"));
		assertThat(DiscountRules.calculateCredit(feeOnly, List.of(), SETTINGS, money("50.00"), null))
			.isEqualTo(new Refused(PromotionInvalidInputException.NOTHING_TO_DISCOUNT));
	}

	@Test
	void creditComesAfterTheCodeOnWhatItLeaves() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "200.00"));
		OtherDiscount code = new OtherDiscount(money("150.00"), false, List.of(new LineShare(1, new BigDecimal("150.00"))));

		Discount discount = discount(
				DiscountRules.calculateCredit(invoice, List.of(code), SETTINGS, money("100.00"), null));

		// 200 less the code's 150 leaves 50; the floor leaves 1.00 of it to pay.
		assertThat(discount.amount()).isEqualTo(money("49.00"));
		assertThat(discount.cappedBy()).isEqualTo(DiscountCap.MINIMUM_AMOUNT_TO_PAY);
	}

	@Test
	void noCreditIsNoCreditAvailable() {
		InvoiceView invoice = invoice(money("0"), line(1, InvoiceItem.VISIT, "200.00"));

		assertThat(DiscountRules.calculateCredit(invoice, List.of(), SETTINGS, money("0.00"), null))
			.isEqualTo(new Refused(PromotionInvalidInputException.NO_CREDIT_AVAILABLE));
	}

	private static Discount discount(Outcome outcome) {
		assertThat(outcome).isInstanceOf(Discount.class);
		return (Discount) outcome;
	}

	private static Terms percent(String percent, @Nullable Money maximum) {
		return new Terms(DiscountType.PERCENTAGE, new BigDecimal(percent), maximum, null, null,
				Set.of(DiscountableItem.VISIT));
	}

	private static Terms fixed(String amount) {
		return new Terms(DiscountType.FIXED_AMOUNT, null, null, money(amount), null, Set.of(DiscountableItem.VISIT));
	}

	private static Money money(String amount) {
		return Money.of(amount, CODE);
	}

	private static InvoiceLineView line(int number, InvoiceItem item, String amount) {
		return new InvoiceLineView(number, item, 1, money(amount), money(amount), null, null);
	}

	private static InvoiceView invoice(Money credited, InvoiceLineView... lines) {
		Money total = List.of(lines).stream().map(InvoiceLineView::amount).reduce(Money.zero(CODE), Money::plus);
		return new InvoiceView(UUID.randomUUID(), UUID.randomUUID(), InvoiceKind.ADDITIONAL, InvoiceStatus.ISSUED,
				"INV-1", UUID.randomUUID(), null, null, null, null, Instant.EPOCH, null, null, total, credited,
				Money.zero(CODE), total.minus(credited), List.of(lines), 0);
	}

}
