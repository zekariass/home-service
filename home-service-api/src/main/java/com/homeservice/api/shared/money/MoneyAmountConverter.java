package com.homeservice.api.shared.money;

import java.math.BigDecimal;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import org.jspecify.annotations.Nullable;

/**
 * Guards the {@code numeric(19,4)} amount column of {@link Money}. PostgreSQL silently rounds a
 * value with more decimal places than the column's scale, which would change an amount without
 * anyone deciding how. This converter refuses such a value instead, so callers round explicitly
 * first. It only knows the column's 4 decimal places, not the currency's exponent: alignment to
 * the exponent is the entity's job ({@link Money#requireAligned}). It also refuses more integer digits than the column holds, with a clearer message than
 * the database's overflow error. Loaded amounts have their trailing zeros removed, so the column's
 * scale does not leak into the domain.
 */
@Converter
class MoneyAmountConverter implements AttributeConverter<BigDecimal, BigDecimal> {

	static final int PRECISION = 19;

	static final int SCALE = 4;

	@Override
	public @Nullable BigDecimal convertToDatabaseColumn(@Nullable BigDecimal amount) {
		if (amount == null) {
			return null;
		}
		BigDecimal stripped = amount.stripTrailingZeros();
		if (stripped.scale() > SCALE) {
			throw new IllegalArgumentException("Money amount " + amount.toPlainString() + " has more than " + SCALE
					+ " decimal places and cannot be stored without rounding; round it explicitly first");
		}
		if (stripped.precision() - stripped.scale() > PRECISION - SCALE) {
			throw new IllegalArgumentException("Money amount " + amount.toPlainString() + " has more than "
					+ (PRECISION - SCALE) + " integer digits and cannot be stored");
		}
		return amount;
	}

	@Override
	public @Nullable BigDecimal convertToEntityAttribute(@Nullable BigDecimal column) {
		if (column == null) {
			return null;
		}
		BigDecimal stripped = column.stripTrailingZeros();
		return (stripped.scale() < 0) ? stripped.setScale(0) : stripped;
	}

}
