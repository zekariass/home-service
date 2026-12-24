package com.homeservice.api.markets.persistence;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One opening interval of a market's week, in the market's time zone (Design §8.3). Market-scoped.
 * A day without intervals is closed.
 */
@Entity
@Table(name = "business_hours")
public class BusinessHoursEntity extends MarketScopedEntity {

	/** ISO 8601 day of week, 1 (Monday) to 7 (Sunday). */
	@Column(name = "day_of_week", nullable = false)
	private int dayOfWeek;

	@Column(name = "opens_at", nullable = false)
	private @Nullable LocalTime opensAt;

	@Column(name = "closes_at", nullable = false)
	private @Nullable LocalTime closesAt;

	/** Whether the interval is a placeholder rather than the market's real hours. */
	@Column(name = "illustrative", nullable = false)
	private boolean illustrative;

	/** For JPA. */
	protected BusinessHoursEntity() {
	}

	public BusinessHoursEntity(DayOfWeek dayOfWeek, LocalTime opensAt, LocalTime closesAt, boolean illustrative) {
		if (!opensAt.isBefore(closesAt)) {
			throw new IllegalArgumentException("An interval opens before it closes: " + opensAt + " to " + closesAt);
		}
		this.dayOfWeek = dayOfWeek.getValue();
		this.opensAt = opensAt;
		this.closesAt = closesAt;
		this.illustrative = illustrative;
	}

	public DayOfWeek getDayOfWeek() {
		return DayOfWeek.of(dayOfWeek);
	}

	public LocalTime getOpensAt() {
		return Objects.requireNonNull(opensAt, "opensAt");
	}

	public LocalTime getClosesAt() {
		return Objects.requireNonNull(closesAt, "closesAt");
	}

	public boolean isIllustrative() {
		return illustrative;
	}

}
