package com.homeservice.api.provider.persistence;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One local date that differs from the weekly pattern (provider.yaml AvailabilityExceptionInput): a
 * day off, or a day with changed hours whose slots are {@link ExceptionSlotEntity} rows.
 */
@Entity
@Table(name = "provider_availability_exceptions")
public class AvailabilityExceptionEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "exception_date", nullable = false, updatable = false)
	private LocalDate date;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, updatable = false)
	private ExceptionKind kind;

	@Enumerated(EnumType.STRING)
	@Column(name = "created_by_type", nullable = false, updatable = false)
	private ProviderActor.@Nullable Type createdByType;

	@Column(name = "created_by_staff_id", updatable = false)
	private @Nullable UUID createdByStaffId;

	protected AvailabilityExceptionEntity() {
		this.providerId = new UUID(0, 0);
		this.date = LocalDate.EPOCH;
		this.kind = ExceptionKind.DAY_OFF;
	}

	public AvailabilityExceptionEntity(UUID providerId, LocalDate date, ExceptionKind kind, ProviderActor createdBy) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.date = Objects.requireNonNull(date, "date");
		this.kind = Objects.requireNonNull(kind, "kind");
		this.createdByType = createdBy.type();
		this.createdByStaffId = createdBy.staffId();
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public LocalDate getDate() {
		return date;
	}

	public ExceptionKind getKind() {
		return kind;
	}

	public ProviderActor getCreatedBy() {
		return ActorColumns.of(createdByType, createdByStaffId);
	}

}
