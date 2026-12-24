package com.homeservice.api.billing.persistence;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One market's number series of one document type (Design §10.11): the prefix, the minimum width
 * and the next sequence. Seeded per market by migration (illustrative until decision D6). A number
 * is taken only with the row locked, inside the transaction that issues the document
 * ({@link NumberSeriesRepository#lockSeries}), so numbers have no gaps.
 */
@Entity
@Table(name = "billing_number_series")
public class NumberSeriesEntity extends MarketScopedEntity {

	@Enumerated(EnumType.STRING)
	@Column(name = "series", nullable = false, length = 20, updatable = false)
	private DocumentSeries series;

	@Column(name = "prefix", nullable = false, length = 16)
	private String prefix;

	@Column(name = "minimum_digits", nullable = false)
	private int minimumDigits;

	@Column(name = "next_number", nullable = false)
	private long nextNumber;

	/** For JPA. */
	protected NumberSeriesEntity() {
		this.series = DocumentSeries.INVOICE;
		this.prefix = "";
	}

	/**
	 * Takes the next number of the series and moves the series on by one.
	 * @return the sequence and its formatted number
	 */
	public TakenNumber take() {
		long sequence = this.nextNumber;
		this.nextNumber = Math.addExact(sequence, 1);
		String digits = Long.toString(sequence);
		String padded = (digits.length() >= this.minimumDigits) ? digits
				: "0".repeat(this.minimumDigits - digits.length()) + digits;
		return new TakenNumber(sequence, this.prefix + padded);
	}

	public DocumentSeries getSeries() {
		return this.series;
	}

	public long getNextNumber() {
		return this.nextNumber;
	}

	/** A number taken from a series. */
	public record TakenNumber(long sequence, String number) {

		public TakenNumber {
			Objects.requireNonNull(number, "number");
			if (number.length() > 32) {
				throw new IllegalStateException("A document number has at most 32 characters: " + number);
			}
		}

	}

}
