package com.homeservice.api.provider.persistence;

import java.time.Instant;
import java.time.ZoneId;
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
 * A provider's availability (provider.yaml AdminProviderAvailability): the time zone its wall-clock
 * times are in, who changed it last, and the optimistic-lock version that every change of the
 * weekly pattern or the exceptions bumps. The slots and exceptions are their own rows.
 */
@Entity
@Table(name = "provider_availabilities")
public class ProviderAvailabilityEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "time_zone", nullable = false)
	private ZoneId timeZone;

	@Column(name = "changed_at", nullable = false)
	private Instant changedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "updated_by_type", nullable = false)
	private ProviderActor.@Nullable Type updatedByType;

	@Column(name = "updated_by_staff_id")
	private @Nullable UUID updatedByStaffId;

	protected ProviderAvailabilityEntity() {
		this.providerId = new UUID(0, 0);
		this.timeZone = ZoneId.of("UTC");
		this.changedAt = Instant.EPOCH;
	}

	public ProviderAvailabilityEntity(UUID providerId, ZoneId timeZone, ProviderActor by, Instant at) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.timeZone = Objects.requireNonNull(timeZone, "timeZone");
		this.changedAt = Objects.requireNonNull(at, "at");
		this.updatedByType = by.type();
		this.updatedByStaffId = by.staffId();
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/**
	 * Records that the pattern or the exceptions changed: when, by whom, and the zone the provider
	 * is in now.
	 * @return whether a column changed, so the row's version is bumped when it is flushed; when
	 * none did (the same actor at the same instant), the caller forces the bump
	 */
	public boolean changed(ZoneId zone, ProviderActor by, Instant at) {
		boolean same = this.timeZone.equals(zone) && this.changedAt.equals(at) && this.updatedByType == by.type()
				&& Objects.equals(this.updatedByStaffId, by.staffId());
		this.timeZone = Objects.requireNonNull(zone, "zone");
		this.changedAt = Objects.requireNonNull(at, "at");
		this.updatedByType = by.type();
		this.updatedByStaffId = by.staffId();
		return !same;
	}

	public UUID getProviderId() {
		return providerId;
	}

	public ZoneId getTimeZone() {
		return timeZone;
	}

	public Instant getChangedAt() {
		return changedAt;
	}

	public ProviderActor getUpdatedBy() {
		return ActorColumns.of(updatedByType, updatedByStaffId);
	}

	@Override
	public String toString() {
		return "ProviderAvailabilityEntity[id=" + getId() + "]";
	}

}
