package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.homeservice.api.shared.money.Money;

/**
 * P0.24's acceptance criterion: changing a customer discount never changes provider pay (Design
 * §10.8: the pay book is separate from the price book, so promotions, rounding and customer
 * surcharges cannot change pay by accident). Three guards prove it, each of which fails if the
 * separation is broken:
 * <ol>
 * <li>{@code PayFactsTests}: the facts, the only input besides the pay book, have no price,
 * discount or other amount except the explicit commissionable amount;</li>
 * <li>{@code PayRulesDependencyTests}: the pay rules depend on none of the pricing, promotions,
 * billing, booking or customer modules, so they cannot read a price another way;</li>
 * <li>{@link #theCommissionableAmountChangesNoOtherRuleType}, here: even if a caller passed a
 * discounted amount, only a commission rule reads it.</li>
 * </ol>
 * For a commission pay book the commissionable amount must be taken before customer discounts
 * (open question 2); {@link #whatTheCustomerPaysWouldMakeACommissionDependOnTheDiscount} shows why.
 * Values are illustrative.
 */
class CustomerDiscountDoesNotChangePayTests {

	static final UUID ASSIGNMENT = UUID.fromString("01a2a257-0000-7000-8000-0000000000d1");

	static final UUID OCCURRENCE = UUID.fromString("01a2a257-0000-7000-8000-0000000000d2");

	static final Instant START = Instant.parse("2031-03-04T06:00:00Z");

	static final Money LIST_PRICE = Money.of("1250.00", "ETB");

	/** What the customer pays without a discount, after a 15 % promotion, and with a full credit. */
	static final List<Money> CUSTOMER_PAYS = List.of(LIST_PRICE, Money.of("1062.50", "ETB"), Money.of("0.00", "ETB"));

	static Stream<Arguments> assignments() {
		List<Arguments> cases = new ArrayList<>();
		for (PayOutcome outcome : PayOutcome.values()) {
			for (boolean holiday : new boolean[] { false, true }) {
				cases.add(Arguments.of("hourly", IllustrativePayBooks.ETB_HOURLY, "cleaning.deep", "level-2", outcome,
						holiday));
				cases.add(Arguments.of("shift", IllustrativePayBooks.ETB_MIXED, "placement.live-out", null, outcome,
						holiday));
				cases.add(Arguments.of("per job", IllustrativePayBooks.ETB_MIXED, "handyman.tv-mount", null, outcome,
						holiday));
				cases.add(Arguments.of("hourly default", IllustrativePayBooks.ETB_MIXED, "cleaning.standard", null,
						outcome, holiday));
			}
		}
		return cases.stream();
	}

	@ParameterizedTest(name = "{0}, {4}, holiday {5}")
	@MethodSource("assignments")
	void theCommissionableAmountChangesNoOtherRuleType(String name, String payBook, String jobType, String level,
			PayOutcome outcome, boolean holiday) {
		PayFacts facts = facts(jobType, level, outcome);
		PayResult withoutAmount = IllustrativePayBooks.evaluate(payBook, facts, holiday);

		List<PayResult> withEachAmount = CUSTOMER_PAYS.stream()
			.map(amount -> IllustrativePayBooks.evaluate(payBook, facts.withCommissionableAmount(amount), holiday))
			.toList();

		assertThat(withoutAmount.total().isPositive()).isTrue();
		assertThat(withEachAmount).allSatisfy(result -> assertThat(result).isEqualTo(withoutAmount));
	}

	@Test
	void whatTheCustomerPaysWouldMakeACommissionDependOnTheDiscount() {
		// The mistake open question 2 guards against: a commission on what the customer pays.
		List<Money> pay = CUSTOMER_PAYS.stream()
			.map(customerPays -> IllustrativePayBooks.evaluate(IllustrativePayBooks.ETB_COMMISSION,
					facts("cleaning.standard", null, PayOutcome.COMPLETED).withCommissionableAmount(customerPays),
					false))
			.map(PayResult::total)
			.toList();

		assertThat(pay).doesNotHaveDuplicates();
	}

	private static PayFacts facts(String jobType, String level, PayOutcome outcome) {
		return PayFacts.of(ASSIGNMENT, OCCURRENCE, jobType, "cleaner", level, START, START.plus(Duration.ofMinutes(190)),
				ZoneId.of("Africa/Addis_Ababa"), outcome);
	}

}
