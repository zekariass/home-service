package com.homeservice.api.booking.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * An offer for a request (Design §15.7, "Offer (versions)"): a row of {@code offers}. Its versions
 * are {@link OfferVersionEntity} rows. Every change of a version calls {@link #changed}, so the
 * offer's optimistic-lock version (the contract's {@code lockVersion}) changes with every version
 * transition, whoever makes it.
 */
@Entity
@Table(name = "offers")
public class OfferEntity extends MarketScopedEntity {

	@Column(name = "reference", nullable = false, updatable = false, length = 16)
	private String reference;

	@Column(name = "request_id", nullable = false, updatable = false)
	private UUID requestId;

	@Column(name = "created_by_staff_id", nullable = false, updatable = false)
	private UUID createdByStaffId;

	@Column(name = "changed_at", nullable = false)
	private Instant changedAt;

	/** For JPA. */
	protected OfferEntity() {
		this.reference = "";
		this.requestId = new UUID(0, 0);
		this.createdByStaffId = new UUID(0, 0);
		this.changedAt = Instant.EPOCH;
	}

	public OfferEntity(String reference, UUID requestId, UUID createdByStaffId, Instant createdAt) {
		this.reference = Objects.requireNonNull(reference, "reference");
		this.requestId = Objects.requireNonNull(requestId, "requestId");
		this.createdByStaffId = Objects.requireNonNull(createdByStaffId, "createdByStaffId");
		this.changedAt = Objects.requireNonNull(createdAt, "createdAt");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "The offer is not saved yet");
	}

	/**
	 * Records that the offer or one of its versions changed. The time is the injected clock's; if it
	 * equals the stored one (a fixed test clock), it moves on by a microsecond so the row is always
	 * written and its version always changes.
	 */
	public void changed(Instant at) {
		this.changedAt = at.isAfter(this.changedAt) ? at : this.changedAt.plusNanos(1_000);
	}

	public String getReference() {
		return this.reference;
	}

	public UUID getRequestId() {
		return this.requestId;
	}

	public UUID getCreatedByStaffId() {
		return this.createdByStaffId;
	}

	public Instant getChangedAt() {
		return this.changedAt;
	}

	@Override
	public String toString() {
		return "OfferEntity[id=" + getId() + ", reference=" + this.reference + "]";
	}

}
