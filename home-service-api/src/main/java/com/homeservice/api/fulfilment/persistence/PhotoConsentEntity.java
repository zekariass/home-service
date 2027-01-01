package com.homeservice.api.fulfilment.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * The customers' completion photo decisions for one occurrence (table
 * {@code fulfilment_photo_consents}; Q9): the recipient grants or refuses, the payer of a gift can
 * only refuse, and a refusal by either wins.
 */
@Entity
@Table(name = "fulfilment_photo_consents")
public class PhotoConsentEntity extends MarketScopedEntity {

	@Column(name = "occurrence_id", nullable = false, updatable = false)
	private UUID occurrenceId;

	@Column(name = "recipient_granted")
	private @Nullable Boolean recipientGranted;

	@Column(name = "recipient_decided_at")
	private @Nullable Instant recipientDecidedAt;

	@Column(name = "payer_refused", nullable = false)
	private boolean payerRefused;

	@Column(name = "payer_decided_at")
	private @Nullable Instant payerDecidedAt;

	/** For JPA. */
	protected PhotoConsentEntity() {
		this.occurrenceId = new UUID(0, 0);
	}

	/** No decision yet. */
	public PhotoConsentEntity(UUID occurrenceId) {
		this.occurrenceId = Objects.requireNonNull(occurrenceId, "occurrenceId");
	}

	public UUID getOccurrenceId() {
		return this.occurrenceId;
	}

	/** The effective consent: granted by the recipient and not refused by the payer. */
	public boolean granted() {
		return Boolean.TRUE.equals(this.recipientGranted) && !this.payerRefused;
	}

	/** The last decision by either, if any. */
	public @Nullable Instant decidedAt() {
		if (this.recipientDecidedAt == null) {
			return this.payerDecidedAt;
		}
		if (this.payerDecidedAt == null) {
			return this.recipientDecidedAt;
		}
		return this.recipientDecidedAt.isAfter(this.payerDecidedAt) ? this.recipientDecidedAt : this.payerDecidedAt;
	}

	/** The recipient's decision; the same value again changes nothing. */
	public void decideAsRecipient(boolean granted, Instant at) {
		if (this.recipientGranted == null || this.recipientGranted != granted) {
			this.recipientGranted = granted;
			this.recipientDecidedAt = Objects.requireNonNull(at, "at");
		}
	}

	/** The payer's refusal (a payer can only refuse); refusing again changes nothing. */
	public void refuseAsPayer(Instant at) {
		if (!this.payerRefused) {
			this.payerRefused = true;
			this.payerDecidedAt = Objects.requireNonNull(at, "at");
		}
	}

}
