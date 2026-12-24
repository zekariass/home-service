package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.homeservice.api.shared.money.Money;

/**
 * P0.24's acceptance criterion: changing a customer discount never changes provider pay (Design
 * §10.8: the pay book is separate from the price book, so promotions, rounding and customer
 * surcharges cannot change pay by accident).
 * <p>
 * The same assignment is paid for three versions of its customer order: without a discount, with
 * a 15 % promotion and fully paid by a service credit. The pay facts are built from the
 * assignment alone, as P1.F1 will build them; the only amount they can carry is the
 * commissionable amount, taken before customer discounts (open question 2). The pay must be
 * identical for every pay book, rule type and outcome. {@code PayFactsTests} proves the facts
 * have no other way in for a customer price, and {@link #theCommissionableAmountChangesNoOtherRuleType}
 * that no rule type but the commission reads that amount. Values are illustrative.
 */
class CustomerDiscountDoesNotChangePayTests {

	static final UUID ASSIGNMENT = UUID.fromString("01a2a257-0000-7000-8000-0000000000d1");

	static final Instant START = Instant.parse("2031-03-04T06:00:00Z");

	/** A customer's order as the price book (P0.23) will produce it, simplified. */
	record CustomerOrder(Money listPrice, Money discount) {

		Money customerPays() {
			return this.listPrice.minus(this.discount);
		}

	}

	static final Money LIST_PRICE = Money.of("1250.00", "ETB");

	static final List<CustomerOrder> ORDERS = List.of(new CustomerOrder(LIST_PRICE, Money.of("0.00", "ETB")),
			new CustomerOrder(LIST_PRICE, Money.of("187.50", "ETB")), new CustomerOrder(LIST_PRICE, LIST_PRICE));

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
				cases.add(Arguments.of("commission", IllustrativePayBooks.ETB_COMMISSION, "cleaning.standard", null,
						outcome, holiday));
			}
		}
		return cases.stream();
	}

	@ParameterizedTest(name = "{0}, {4}, holiday {5}")
	@MethodSource("assignments")
	void theSameAssignmentIsPaidTheSameWhateverTheCustomerDiscount(String name, String payBook, String jobType,
			String level, PayOutcome outcome, boolean holiday) {
		List<PayResult> pay = ORDERS.stream()
			.map(order -> IllustrativePayBooks.evaluate(payBook, facts(jobType, level, outcome, order), holiday))
			.toList();

		assertThat(ORDERS).extracting(CustomerOrder::customerPays).doesNotHaveDuplicates();
		assertThat(pay.getFirst().total().isPositive()).isTrue();
		assertThat(pay).allSatisfy(result -> assertThat(result).isEqualTo(pay.getFirst()));
	}

	@ParameterizedTest(name = "{0}, {4}, holiday {5}")
	@MethodSource("assignments")
	void theCommissionableAmountChangesNoOtherRuleType(String name, String payBook, String jobType, String level,
			PayOutcome outcome, boolean holiday) {
		PayFacts facts = PayFacts.of(ASSIGNMENT, jobType, "cleaner", level, START, START.plus(Duration.ofHours(3)),
				ZoneId.of("Africa/Addis_Ababa"), outcome);
		PayResult small = IllustrativePayBooks.evaluate(payBook, facts.withCommissionableAmount(Money.of("100", "ETB")),
				holiday);
		PayResult large = IllustrativePayBooks.evaluate(payBook,
				facts.withCommissionableAmount(Money.of("100000", "ETB")), holiday);

		if (payBook.contains("COMMISSION_PERCENTAGE")) {
			assertThat(large.total()).isNotEqualTo(small.total());
		}
		else {
			assertThat(large).isEqualTo(small);
			assertThat(large)
				.isEqualTo(IllustrativePayBooks.evaluate(payBook, facts, holiday));
		}
	}

	@org.junit.jupiter.api.Test
	void passingWhatTheCustomerPaysWouldMakeACommissionDependOnTheDiscount() {
		// Why the commissionable amount must be taken before discounts: this is the mistake the
		// tests above would catch for a commission pay book.
		List<Money> pay = ORDERS.stream()
			.map(order -> IllustrativePayBooks.evaluate(IllustrativePayBooks.ETB_COMMISSION,
					facts("cleaning.standard", null, PayOutcome.COMPLETED, order)
						.withCommissionableAmount(order.customerPays()),
					false))
			.map(PayResult::total)
			.toList();

		assertThat(pay).doesNotHaveDuplicates();
	}

	/**
	 * The facts of the assignment. The order enters only as the commissionable amount, which is
	 * the price before customer discounts (open question 2), never what the customer pays.
	 */
	private static PayFacts facts(String jobType, String level, PayOutcome outcome, CustomerOrder order) {
		return PayFacts
			.of(ASSIGNMENT, jobType, "cleaner", level, START, START.plus(Duration.ofMinutes(190)),
					ZoneId.of("Africa/Addis_Ababa"), outcome)
			.withCommissionableAmount(order.listPrice());
	}

}
