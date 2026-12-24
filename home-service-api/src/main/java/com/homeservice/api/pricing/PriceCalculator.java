package com.homeservice.api.pricing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.catalogue.forms.DimensionSpec;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;

/**
 * Evaluates a {@link PriceBook} for one {@link PriceInput}, in the order of {@link PriceRuleType}.
 * A pure function of the price book and the input: no clock, no database, no default of any kind,
 * so the same version and input always give the same price, in every environment (that is what
 * lets a snapshot be reproduced from its stored versions).
 * <p>
 * Internal to the pricing module.
 */
final class PriceCalculator {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	/**
	 * The largest amount any line, subtotal or total may reach, exclusive: what a
	 * {@code numeric(19,4)} column holds. A technical bound against overflow, not a business value.
	 */
	static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000000");

	private PriceCalculator() {
	}

	/**
	 * The price of {@code input} by {@code book}.
	 * @throws InvalidPriceInputException if the book does not price the variant, a dimension has
	 * another kind than the book declares, or the price exceeds {@link #MAX_AMOUNT}
	 */
	static PriceQuote calculate(PriceBook book, PriceBookVersion version, String serviceCode, PriceInput input) {
		checkInput(book, input);
		CurrencyDefinition currency = book.currency();
		PriceBook.Rounding rounding = book.rounding();
		MoneyRounding lineRounding = rounding.lines(currency);
		List<PriceLine> lines = new ArrayList<>();
		Money zero = Money.zero(currency.code());

		// 1. Charges: base, per unit and tiered.
		Money subtotal = zero;
		for (PriceBook.Rule rule : book.rules()) {
			PriceLine line = switch (rule) {
				case PriceBook.Base base when base.when().holds(input) -> line(base, null, null, null, base.amount());
				case PriceBook.PerUnit perUnit when perUnit.when().holds(input) -> perUnit(perUnit, input);
				case PriceBook.Tiered tiered when tiered.when().holds(input) -> tiered(tiered, input);
				default -> null;
			};
			if (line != null) {
				lines.add(line);
				subtotal = checked(subtotal.plus(line.amount()));
			}
		}

		// 2. Minimum: top the charges up to each minimum that applies.
		for (PriceBook.Rule rule : book.rules()) {
			if (rule instanceof PriceBook.Minimum minimum && minimum.when().holds(input)
					&& subtotal.isLessThan(minimum.amount())) {
				Money topUp = minimum.amount().minus(subtotal);
				lines.add(line(minimum, null, null, null, topUp));
				subtotal = minimum.amount();
			}
		}

		// 3. Surcharges, each on the subtotal after the minimum; they do not compound.
		Money surchargeBase = subtotal;
		for (PriceBook.Rule rule : book.rules()) {
			if (rule instanceof PriceBook.Adjustment surcharge && surcharge.type() == PriceRuleType.SURCHARGE
					&& surcharge.when().holds(input)) {
				Money amount = adjustment(surcharge, surchargeBase, lineRounding);
				if (amount.isPositive()) {
					lines.add(line(surcharge, null, null, surcharge.percent(), amount));
					subtotal = checked(subtotal.plus(amount));
				}
			}
		}

		// 4. Discounts, each on the subtotal after surcharges; together at most that subtotal.
		Money discountBase = subtotal;
		for (PriceBook.Rule rule : book.rules()) {
			if (rule instanceof PriceBook.Adjustment discount && discount.type() == PriceRuleType.DISCOUNT
					&& discount.when().holds(input)) {
				Money amount = adjustment(discount, discountBase, lineRounding);
				if (amount.isGreaterThan(subtotal)) {
					amount = subtotal;
				}
				if (amount.isPositive()) {
					lines.add(line(discount, null, null, discount.percent(), amount.negate()));
					subtotal = subtotal.minus(amount);
				}
			}
		}

		// 5. Customer-facing rounding of the price before tax.
		Money rounded = checked(subtotal.round(rounding.customerFacing(currency)));
		if (!rounded.equals(subtotal)) {
			lines.add(line(rounding, null, null, null, rounded.minus(subtotal)));
		}
		subtotal = rounded;

		// 6. Taxes on the rounded price: added, or shown as included.
		Money total = subtotal;
		for (PriceBook.Rule rule : book.rules()) {
			if (rule instanceof PriceBook.Tax tax) {
				MoneyRounding taxRounding = MoneyRounding.toMinorUnit(currency, tax.mode());
				if (tax.inclusive()) {
					Money included = subtotal.multipliedBy(tax.rate()).dividedBy(HUNDRED.add(tax.rate()), taxRounding);
					lines.add(new PriceLine(tax.code(), tax.type(), tax.labels(), null, null, tax.rate(),
							included.toCurrencyPrecision(currency), true));
				}
				else {
					Money added = subtotal.multipliedBy(tax.rate().movePointLeft(2)).round(taxRounding);
					lines.add(line(tax, null, null, tax.rate(), added));
					total = checked(total.plus(added));
				}
			}
		}

		return new PriceQuote(version, serviceCode, input.variantCode(), lines, total.toCurrencyPrecision(currency),
				rounding.view());
	}

	private static void checkInput(PriceBook book, PriceInput input) {
		if (!book.variants().contains(input.variantCode())) {
			throw new InvalidPriceInputException("The price book does not price variant '" + input.variantCode() + "'");
		}
		for (Map.Entry<String, DimensionSpec.Kind> declared : book.dimensions().entrySet()) {
			Optional<DimensionValue> value = input.dimensions().get(declared.getKey());
			if (value.isPresent() && kind(value.get()) != declared.getValue()) {
				throw new InvalidPriceInputException("Dimension '" + declared.getKey() + "' must be a "
						+ declared.getValue() + ", not a " + kind(value.get()));
			}
		}
	}

	static DimensionSpec.Kind kind(DimensionValue value) {
		return switch (value) {
			case DimensionValue.Count count -> DimensionSpec.Kind.COUNT;
			case DimensionValue.Code code -> DimensionSpec.Kind.CODE;
			case DimensionValue.Flag flag -> DimensionSpec.Kind.FLAG;
			case DimensionValue.Codes codes -> DimensionSpec.Kind.CODES;
		};
	}

	private static @Nullable PriceLine perUnit(PriceBook.PerUnit rule, PriceInput input) {
		long quantity = input.dimensions().get(rule.dimension()).map(PriceCalculator::units).orElse(0L);
		if (quantity <= 0) {
			return null;
		}
		return line(rule, quantity, rule.rate(), null, checked(rule.rate().multipliedBy(quantity)));
	}

	private static long units(DimensionValue value) {
		return switch (value) {
			case DimensionValue.Count count -> count.value();
			case DimensionValue.Codes codes -> codes.values().size();
			default -> 0L;
		};
	}

	private static @Nullable PriceLine tiered(PriceBook.Tiered rule, PriceInput input) {
		Optional<DimensionValue> value = input.dimensions().get(rule.dimension());
		if (value.isEmpty() || !(value.get() instanceof DimensionValue.Count count) || count.value() <= 0) {
			return null;
		}
		long quantity = count.value();
		return switch (rule.mode()) {
			case FLAT -> line(rule, quantity, null, null, tierOf(rule, quantity).amount());
			case VOLUME -> {
				Money unit = tierOf(rule, quantity).amount();
				yield line(rule, quantity, unit, null, checked(unit.multipliedBy(quantity)));
			}
			case GRADUATED -> {
				Money amount = Money.zero(rule.tiers().get(0).amount().currency());
				long below = 0;
				for (PriceBook.Tier tier : rule.tiers()) {
					long upTo = (tier.upTo() == null) ? quantity : Math.min(tier.upTo(), quantity);
					if (upTo > below) {
						amount = checked(amount.plus(tier.amount().multipliedBy(upTo - below)));
						below = upTo;
					}
					if (below >= quantity) {
						break;
					}
				}
				yield line(rule, quantity, null, null, amount);
			}
		};
	}

	private static PriceBook.Tier tierOf(PriceBook.Tiered rule, long quantity) {
		for (PriceBook.Tier tier : rule.tiers()) {
			if (tier.upTo() == null || quantity <= tier.upTo()) {
				return tier;
			}
		}
		throw new IllegalStateException("The last tier of a tiered rule is open-ended");
	}

	private static Money adjustment(PriceBook.Adjustment rule, Money base, MoneyRounding lineRounding) {
		if (rule.amount() != null) {
			return rule.amount();
		}
		BigDecimal percent = rule.percent();
		if (percent == null) {
			throw new IllegalStateException("An adjustment has a percentage or an amount");
		}
		return base.multipliedBy(percent.movePointLeft(2)).round(lineRounding);
	}

	private static PriceLine line(PriceBook.Rule rule, @Nullable Long quantity, @Nullable Money unitAmount,
			@Nullable BigDecimal percent, Money amount) {
		return new PriceLine(rule.code(), rule.type(), rule.labels(), quantity, unitAmount, percent, amount, false);
	}

	private static Money checked(Money amount) {
		if (amount.amount().abs().compareTo(MAX_AMOUNT) >= 0) {
			throw new InvalidPriceInputException("The price exceeds the largest amount that can be stored");
		}
		return amount;
	}

}
