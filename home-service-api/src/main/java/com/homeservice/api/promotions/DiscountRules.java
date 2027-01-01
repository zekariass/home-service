package com.homeservice.api.promotions;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.InvoiceLineView;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.promotions.persistence.PromotionCounters.LineShare;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;

/**
 * How much a promotion code takes off an invoice (promotions.yaml STACKING AND AMOUNTS). Pure: no
 * clock, no database. The same calculation decides a new hold and re-checks a held one, so a hold
 * is committed only while it would still be calculated at exactly its amount.
 * <ul>
 * <li><b>base</b>: what the eligible lines still owe: their amounts, less the shares of the
 * invoice's other discounts on them, less every other credit note of the invoice. Billing's credit
 * notes record no per-line split yet (promotions.yaml PROVIDER PAY, Follow-ups), so a credit note
 * that is not a discount is taken from the eligible lines in full: the base is never larger than
 * what the eligible lines can still owe.</li>
 * <li><b>amount</b>: PERCENTAGE: base times percent, rounded to the currency's minor unit with the
 * market's {@code discountRounding} (Q10), capped at {@code maximumDiscount}; FIXED_AMOUNT: the
 * amount, capped at the base.</li>
 * <li><b>floor</b>: the invoice's discounts together leave at least {@code minimumAmountToPay}
 * (Q8).</li>
 * <li><b>split</b>: in proportion to each eligible line's remaining amount, rounded down per line,
 * the remainder on the last eligible line (Q11).</li>
 * <li><b>credit</b>: after the code, on what remains of every discountable line: the lowest of
 * the credit available, the amount the customer asked to use at most, and that base
 * ({@link #calculateCredit}).</li>
 * </ul>
 * Every rule here is the contract's, decided with D13 as docs/DECISION_REGISTER.md recommends (Q2,
 * Q3, Q6, Q8, Q10, Q11). Q2's recommendation that every percentage code has a cap is not enforced
 * yet (promotion terms still allow a percentage without one): a follow-up of P1.Q1a.
 */
final class DiscountRules {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private DiscountRules() {
	}

	/** A code's discount terms. */
	record Terms(DiscountType type, @Nullable BigDecimal percent, @Nullable Money maximumDiscount,
			@Nullable Money fixedAmount, @Nullable Money minimumSpend, Set<DiscountableItem> items) {

		Terms {
			Objects.requireNonNull(type, "type");
			items = Set.copyOf(items);
		}

	}

	/**
	 * Another discount of the invoice, held or applied before this one.
	 * @param applied whether it is APPLIED (its credit note is in the invoice's {@code credited})
	 * @param shares its split across the invoice's lines
	 */
	record OtherDiscount(Money amount, boolean applied, List<LineShare> shares) {

		OtherDiscount {
			shares = List.copyOf(shares);
		}

	}

	/** The market's settings the calculation uses. */
	record Settings(Money minimumAmountToPay, RoundingMode rounding, CurrencyDefinition currency) {

	}

	/** The calculation's outcome: an amount, or the refusal code of applyMyPromotionCode. */
	sealed interface Outcome permits Discount, Refused {

	}

	record Discount(Money amount, @Nullable DiscountCap cappedBy, List<LineShare> shares) implements Outcome {

		Discount {
			shares = List.copyOf(shares);
		}

		/** Without the amount. */
		@Override
		public String toString() {
			return "Discount[cappedBy=" + cappedBy + ", lines=" + shares.size() + "]";
		}

	}

	record Refused(String code) implements Outcome {

	}

	static Outcome calculate(InvoiceView invoice, Terms terms, List<OtherDiscount> others, Settings settings) {
		Base base = base(invoice, terms.items(), others);
		if (base.eligible().isEmpty()) {
			return new Refused(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		}
		String code = invoice.currency();
		// promotions.yaml Q4: the minimum spend is compared with the eligible base before any
		// discount, the eligible lines less the credit notes that are no discount.
		Money minimumSpend = terms.minimumSpend();
		if (minimumSpend != null
				&& max(base.gross().minus(base.creditedElsewhere()), Money.zero(code)).isLessThan(minimumSpend)) {
			return new Refused(PromotionInvalidInputException.MINIMUM_SPEND_NOT_MET);
		}
		if (!base.amount().isPositive()) {
			return new Refused(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		}
		Money amount;
		DiscountCap cappedBy = null;
		if (terms.type() == DiscountType.PERCENTAGE) {
			BigDecimal percent = Objects.requireNonNull(terms.percent(), "percent");
			amount = base.amount().multipliedBy(percent)
				.dividedBy(HUNDRED, MoneyRounding.toMinorUnit(settings.currency(), settings.rounding()));
			Money maximum = terms.maximumDiscount();
			if (maximum != null && amount.isGreaterThan(maximum)) {
				amount = maximum;
				cappedBy = DiscountCap.MAXIMUM_DISCOUNT;
			}
		}
		else {
			amount = Objects.requireNonNull(terms.fixedAmount(), "fixedAmount");
		}
		return finish(invoice, base, amount, cappedBy, others, settings);
	}

	/**
	 * How much service credit takes off the invoice (promotions.yaml STACKING AND AMOUNTS): applied
	 * after the code, on what remains of every discountable line (Q6), the lowest of the credit
	 * available, the amount the customer asked to use at most, and that remaining base, never below
	 * {@code minimumAmountToPay}.
	 * @param others the invoice's code discounts (held and applied) and applied credit discounts:
	 * everything that comes before this credit
	 * @param available the credit that can be held now; zero is {@code no_credit_available}
	 * @param maximum the most the customer asked to use, if they asked
	 */
	static Outcome calculateCredit(InvoiceView invoice, List<OtherDiscount> others, Settings settings, Money available,
			@Nullable Money maximum) {
		if (!available.isPositive()) {
			return new Refused(PromotionInvalidInputException.NO_CREDIT_AVAILABLE);
		}
		Base base = base(invoice, DiscountableItem.CREDIT_ITEMS, others);
		if (base.eligible().isEmpty() || !base.amount().isPositive()) {
			return new Refused(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		}
		Money amount = available;
		DiscountCap cappedBy = DiscountCap.AVAILABLE_CREDIT;
		if (maximum != null && maximum.isLessThan(amount)) {
			amount = maximum;
			cappedBy = DiscountCap.REQUESTED_AMOUNT;
		}
		return finish(invoice, base, amount, cappedBy, others, settings);
	}

	/**
	 * What the eligible lines still owe: each line's amount less the other discounts' shares on it,
	 * and in all, less every credit note of the invoice that is no discount.
	 */
	private record Base(List<InvoiceLineView> eligible, List<Money> available, Money gross, Money creditedElsewhere,
			Money amount) {

	}

	private static Base base(InvoiceView invoice, Set<DiscountableItem> items, List<OtherDiscount> others) {
		String code = invoice.currency();
		List<InvoiceLineView> eligible = invoice.lines()
			.stream()
			.filter(line -> DiscountableItem.of(line.item()).filter(items::contains).isPresent())
			.toList();
		Money gross = eligible.stream().map(InvoiceLineView::amount).reduce(Money.zero(code), Money::plus);
		Money applied = Money.zero(code);
		for (OtherDiscount other : others) {
			if (other.applied()) {
				applied = applied.plus(other.amount());
			}
		}
		// The invoice's credit notes that are no discount (goodwill, a correction): they come off
		// the base, as the discounts' own shares do below.
		Money creditedElsewhere = max(invoice.credited().minus(applied), Money.zero(code));
		List<Money> available = new ArrayList<>();
		Money remaining = Money.zero(code);
		for (InvoiceLineView line : eligible) {
			Money left = line.amount();
			for (OtherDiscount other : others) {
				for (LineShare share : other.shares()) {
					if (share.lineNumber() == line.lineNumber()) {
						left = left.minus(Money.of(share.amount(), code));
					}
				}
			}
			left = max(left, Money.zero(code));
			available.add(left);
			remaining = remaining.plus(left);
		}
		return new Base(eligible, available, gross, creditedElsewhere, remaining.minus(creditedElsewhere));
	}

	/** Caps the amount at the base and at the floor, then splits it across the lines. */
	private static Outcome finish(InvoiceView invoice, Base base, Money amount, @Nullable DiscountCap cappedBy,
			List<OtherDiscount> others, Settings settings) {
		String code = invoice.currency();
		Money held = Money.zero(code);
		for (OtherDiscount other : others) {
			if (!other.applied()) {
				held = held.plus(other.amount());
			}
		}
		DiscountCap cap = cappedBy;
		if (amount.isGreaterThan(base.amount())) {
			amount = base.amount();
			cap = DiscountCap.ELIGIBLE_BASE;
		}
		Money room = invoice.balance().minus(held).minus(settings.minimumAmountToPay());
		if (amount.isGreaterThan(room)) {
			amount = room;
			cap = DiscountCap.MINIMUM_AMOUNT_TO_PAY;
		}
		if (!amount.isPositive()) {
			return new Refused(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		}
		amount = amount.requireAligned(settings.currency());
		return new Discount(amount, cap, split(amount, base.eligible(), base.available(), settings.currency()));
	}

	/**
	 * The amount split across the lines with something left, in proportion to what each has left,
	 * rounded down per line; the remainder on the last such line, and, should it have too little
	 * left, on the lines before it. Every share is at most what its line has left.
	 */
	static List<LineShare> split(Money amount, List<InvoiceLineView> lines, List<Money> available,
			CurrencyDefinition currency) {
		long total = 0;
		List<Integer> indexes = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			if (available.get(i).isPositive()) {
				indexes.add(i);
				total += available.get(i).toMinorUnits(currency);
			}
		}
		long wanted = amount.toMinorUnits(currency);
		if (wanted > total) {
			throw new IllegalArgumentException("A discount larger than what its lines have left");
		}
		long[] shares = new long[lines.size()];
		long given = 0;
		for (int index : indexes) {
			long left = available.get(index).toMinorUnits(currency);
			long share = BigDecimal.valueOf(left)
				.multiply(BigDecimal.valueOf(wanted))
				.divide(BigDecimal.valueOf(total), 0, RoundingMode.DOWN)
				.longValueExact();
			shares[index] = share;
			given += share;
		}
		long remainder = wanted - given;
		for (int k = indexes.size() - 1; k >= 0 && remainder > 0; k--) {
			int index = indexes.get(k);
			long room = available.get(index).toMinorUnits(currency) - shares[index];
			long more = Math.min(room, remainder);
			shares[index] += more;
			remainder -= more;
		}
		List<LineShare> split = new ArrayList<>();
		for (int index : indexes) {
			if (shares[index] > 0) {
				split.add(new LineShare(lines.get(index).lineNumber(),
						Money.ofMinorUnits(shares[index], currency).amount()));
			}
		}
		return split;
	}

	private static Money max(Money a, Money b) {
		return a.isLessThan(b) ? b : a;
	}

	/** The shares as a map from line number to amount, for tests. */
	static Map<Integer, BigDecimal> byLine(List<LineShare> shares) {
		return shares.stream()
			.collect(java.util.stream.Collectors.toMap(LineShare::lineNumber, LineShare::amount));
	}

}
