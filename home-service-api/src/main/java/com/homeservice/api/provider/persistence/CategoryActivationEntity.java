package com.homeservice.api.provider.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A category a provider is or was activated for (Design §7.3 step 9). Activating it again after a
 * deactivation starts a new entry. The deactivation reason is internal free text, never logged.
 */
@Entity
@Table(name = "provider_category_activations")
public class CategoryActivationEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "category_code", nullable = false, updatable = false)
	private String categoryCode;

	@Column(name = "active", nullable = false)
	private boolean active;

	@Enumerated(EnumType.STRING)
	@Column(name = "activated_by_type", nullable = false, updatable = false)
	private ProviderActor.@Nullable Type activatedByType;

	@Column(name = "activated_by_staff_id", updatable = false)
	private @Nullable UUID activatedByStaffId;

	@Column(name = "activated_at", nullable = false, updatable = false)
	private Instant activatedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "deactivated_by_type")
	private ProviderActor.@Nullable Type deactivatedByType;

	@Column(name = "deactivated_by_staff_id")
	private @Nullable UUID deactivatedByStaffId;

	@Column(name = "deactivated_at")
	private @Nullable Instant deactivatedAt;

	@Column(name = "deactivation_reason")
	private @Nullable String deactivationReason;

	protected CategoryActivationEntity() {
		this.providerId = new UUID(0, 0);
		this.categoryCode = "";
		this.activatedAt = Instant.EPOCH;
	}

	public CategoryActivationEntity(UUID providerId, String categoryCode, ProviderActor activatedBy,
			Instant activatedAt) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.categoryCode = Objects.requireNonNull(categoryCode, "categoryCode");
		this.active = true;
		this.activatedByType = activatedBy.type();
		this.activatedByStaffId = activatedBy.staffId();
		this.activatedAt = Objects.requireNonNull(activatedAt, "activatedAt");
	}

	public void deactivate(ProviderActor by, Instant at, String reason) {
		if (!this.active) {
			throw new IllegalStateException("Already deactivated");
		}
		this.active = false;
		this.deactivatedByType = by.type();
		this.deactivatedByStaffId = by.staffId();
		this.deactivatedAt = Objects.requireNonNull(at, "at");
		this.deactivationReason = Objects.requireNonNull(reason, "reason");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public String getCategoryCode() {
		return categoryCode;
	}

	public boolean isActive() {
		return active;
	}

	public ProviderActor getActivatedBy() {
		return ActorColumns.of(activatedByType, activatedByStaffId);
	}

	public Instant getActivatedAt() {
		return activatedAt;
	}

	public @Nullable ProviderActor getDeactivatedBy() {
		return ActorColumns.ofNullable(deactivatedByType, deactivatedByStaffId);
	}

	public @Nullable Instant getDeactivatedAt() {
		return deactivatedAt;
	}

	public @Nullable String getDeactivationReason() {
		return deactivationReason;
	}

}
