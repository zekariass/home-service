package com.homeservice.api.markets.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.homeservice.api.shared.money.CurrencyDefinition;

/**
 * A configured currency (platform reference data, keyed by its ISO 4217 code rather than a UUID
 * because the code is the standard, permanent identifier that money columns store).
 */
@Entity
@Table(name = "currencies")
public class CurrencyEntity {

	@Id
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "code", length = 3)
	private String code;

	@Column(name = "exponent", nullable = false)
	private int exponent;

	@Column(name = "name", nullable = false)
	private String name;

	/** For JPA. */
	protected CurrencyEntity() {
		this.code = "";
		this.name = "";
	}

	public String getCode() {
		return code;
	}

	public int getExponent() {
		return exponent;
	}

	public String getName() {
		return name;
	}

	/** The code and exponent, for {@code Money}. */
	public CurrencyDefinition toDefinition() {
		return new CurrencyDefinition(code, exponent);
	}

}
