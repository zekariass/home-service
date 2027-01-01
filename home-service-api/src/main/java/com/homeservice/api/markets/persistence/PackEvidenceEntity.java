package com.homeservice.api.markets.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * The evidence of one Market Pack EVIDENCE item in one market (markets.yaml, MARKET PACK). Created
 * on the first recording, MISSING; every change goes through the markets module's transition table.
 */
@Entity
@Table(name = "market_pack_evidence")
public class PackEvidenceEntity extends MarketScopedEntity {

	public enum Status {

		MISSING, RECORDED, NOT_APPLICABLE

	}

	@Column(name = "item", nullable = false, updatable = false)
	private String item;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "reference")
	private @Nullable String reference;

	@Column(name = "note")
	private @Nullable String note;

	@Column(name = "recorded_by")
	private @Nullable UUID recordedBy;

	@Column(name = "recorded_at")
	private @Nullable Instant recordedAt;

	protected PackEvidenceEntity() {
		this.item = "";
		this.status = Status.MISSING;
	}

	/** A MISSING record for the item. */
	public PackEvidenceEntity(String item) {
		this.item = Objects.requireNonNull(item, "item");
		this.status = Status.MISSING;
	}

	public String getItem() {
		return item;
	}

	public Status getStatus() {
		return status;
	}

	public @Nullable String getReference() {
		return reference;
	}

	public @Nullable String getNote() {
		return note;
	}

	public @Nullable UUID getRecordedBy() {
		return recordedBy;
	}

	public @Nullable Instant getRecordedAt() {
		return recordedAt;
	}

	/** RECORDED or NOT_APPLICABLE, with where the proof is kept. */
	public void record(Status outcome, String reference, @Nullable String note, UUID recordedBy, Instant recordedAt) {
		if (outcome == Status.MISSING) {
			throw new IllegalArgumentException("Recording needs an outcome");
		}
		this.status = outcome;
		this.reference = Objects.requireNonNull(reference, "reference");
		this.note = note;
		this.recordedBy = Objects.requireNonNull(recordedBy, "recordedBy");
		this.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
	}

	/** Back to MISSING; the withdrawn evidence stays in the status history and the audit log. */
	public void withdraw() {
		this.status = Status.MISSING;
		this.reference = null;
		this.note = null;
		this.recordedBy = null;
		this.recordedAt = null;
	}

}
