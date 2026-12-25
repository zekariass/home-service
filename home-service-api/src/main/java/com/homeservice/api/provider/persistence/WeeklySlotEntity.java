package com.homeservice.api.provider.persistence;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A time range of the weekly pattern, on one weekday, in the availability's time zone. */
@Entity
@Table(name = "provider_weekly_slots")
public class WeeklySlotEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "weekday", nullable = false, updatable = false)
	private DayOfWeek weekday;

	@Column(name = "start_time", nullable = false, updatable = false)
	private LocalTime startTime;

	@Column(name = "end_time", nullable = false, updatable = false)
	private LocalTime endTime;

	protected WeeklySlotEntity() {
		this.providerId = new UUID(0, 0);
		this.weekday = DayOfWeek.MONDAY;
		this.startTime = LocalTime.MIDNIGHT;
		this.endTime = LocalTime.MIDNIGHT;
	}

	public WeeklySlotEntity(UUID providerId, DayOfWeek weekday, LocalTime startTime, LocalTime endTime) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.weekday = Objects.requireNonNull(weekday, "weekday");
		this.startTime = Objects.requireNonNull(startTime, "startTime");
		this.endTime = Objects.requireNonNull(endTime, "endTime");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public DayOfWeek getWeekday() {
		return weekday;
	}

	public LocalTime getStartTime() {
		return startTime;
	}

	public LocalTime getEndTime() {
		return endTime;
	}

}
