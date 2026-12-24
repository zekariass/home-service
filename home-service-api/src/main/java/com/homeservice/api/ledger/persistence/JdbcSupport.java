package com.homeservice.api.ledger.persistence;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/** Column conversions shared by the ledger's repositories. */
final class JdbcSupport {

	private JdbcSupport() {
	}

	/** PostgreSQL keeps microseconds; truncating first makes what is returned equal what is stored. */
	static OffsetDateTime utc(Instant instant) {
		return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
	}

	static Instant instant(ResultSet rs, String column) throws SQLException {
		@Nullable OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return Objects.requireNonNull(value, column).toInstant();
	}

	static UUID uuid(ResultSet rs, String column) throws SQLException {
		return Objects.requireNonNull(rs.getObject(column, UUID.class), column);
	}

	static @Nullable UUID nullableUuid(ResultSet rs, String column) throws SQLException {
		return rs.getObject(column, UUID.class);
	}

	static String string(ResultSet rs, String column) throws SQLException {
		return Objects.requireNonNull(rs.getString(column), column);
	}

	/**
	 * An amount column as Money at its currency's exponent, for example {@code 1250.00} for ETB and
	 * {@code 85000} for UGX, so views and audit details show amounts as the currency does.
	 * @throws ArithmeticException if the stored amount has more decimal places than the currency
	 * allows, which the ledger's database checks prevent
	 */
	static Money money(ResultSet rs, String amountColumn, String currency, int exponent) throws SQLException {
		BigDecimal amount = Objects.requireNonNull(rs.getBigDecimal(amountColumn), amountColumn);
		return Money.of(amount.setScale(exponent, RoundingMode.UNNECESSARY), currency);
	}

}
