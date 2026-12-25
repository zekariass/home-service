package com.homeservice.api.provider.persistence;

import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A time range of a CHANGED_HOURS exception. */
@Entity
@Table(name = "provider_exception_slots")
public class ExceptionSlotEntity extends MarketScopedEntity {

	@Column(name = "exception_id", nullable = false, updatable = false)
	private UUID exceptionId;

	@Column(name = "start_time", nullable = false, updatable = false)
	private LocalTime startTime;

	@Column(name = "end_time", nullable = false, updatable = false)
	private LocalTime endTime;

	protected ExceptionSlotEntity() {
		this.exceptionId = new UUID(0, 0);
		this.startTime = LocalTime.MIDNIGHT;
		this.endTime = LocalTime.MIDNIGHT;
	}

	public ExceptionSlotEntity(UUID exceptionId, LocalTime startTime, LocalTime endTime) {
		this.exceptionId = Objects.requireNonNull(exceptionId, "exceptionId");
		this.startTime = Objects.requireNonNull(startTime, "startTime");
		this.endTime = Objects.requireNonNull(endTime, "endTime");
	}

	public UUID getExceptionId() {
		return exceptionId;
	}

	public LocalTime getStartTime() {
		return startTime;
	}

	public LocalTime getEndTime() {
		return endTime;
	}

}
