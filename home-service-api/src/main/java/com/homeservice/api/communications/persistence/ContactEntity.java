package com.homeservice.api.communications.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.ContactChannel;
import com.homeservice.api.communications.ContactDirection;
import com.homeservice.api.communications.ContactOutcome;
import com.homeservice.api.communications.ContactParticipantType;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * A logged contact or internal note on a record (communications.yaml CONTACT LOG). Never changed
 * after it is logged, except that its summary can be erased. Its {@link #toString} names no free
 * text.
 */
@Entity
@Table(name = "communication_contacts")
public class ContactEntity extends MarketScopedEntity {

	@Column(name = "record_type", nullable = false, updatable = false, length = 64)
	private @Nullable String recordType;

	@Column(name = "record_id", nullable = false, updatable = false)
	private @Nullable UUID recordId;

	@Enumerated(EnumType.STRING)
	@Column(name = "channel", nullable = false, updatable = false, length = 20)
	private @Nullable ContactChannel channel;

	@Enumerated(EnumType.STRING)
	@Column(name = "direction", updatable = false, length = 10)
	private @Nullable ContactDirection direction;

	@Enumerated(EnumType.STRING)
	@Column(name = "participant_type", updatable = false, length = 10)
	private @Nullable ContactParticipantType participantType;

	@Column(name = "participant_id", updatable = false)
	private @Nullable UUID participantId;

	@Enumerated(EnumType.STRING)
	@Column(name = "outcome", updatable = false, length = 30)
	private @Nullable ContactOutcome outcome;

	@Column(name = "occurred_at", nullable = false, updatable = false)
	private @Nullable Instant occurredAt;

	@Column(name = "recorded_at", nullable = false, updatable = false)
	private @Nullable Instant recordedAt;

	@Column(name = "recorded_by", nullable = false, updatable = false)
	private @Nullable UUID recordedBy;

	@Column(name = "summary", length = 1000)
	private @Nullable String summary;

	@Column(name = "status_history_entry_id", updatable = false)
	private @Nullable UUID statusHistoryEntryId;

	@Column(name = "idempotency_key", nullable = false, updatable = false, length = 64)
	private @Nullable String idempotencyKey;

	/** For JPA. */
	protected ContactEntity() {
	}

	/** The participant, direction and outcome are all null for a NOTE, and all set otherwise. */
	public ContactEntity(String recordType, UUID recordId, ContactChannel channel, @Nullable ContactDirection direction,
			@Nullable ContactParticipantType participantType, @Nullable UUID participantId,
			@Nullable ContactOutcome outcome, Instant occurredAt, Instant recordedAt, UUID recordedBy,
			@Nullable String summary, @Nullable UUID statusHistoryEntryId, String idempotencyKey) {
		this.recordType = Objects.requireNonNull(recordType, "recordType");
		this.recordId = Objects.requireNonNull(recordId, "recordId");
		this.channel = Objects.requireNonNull(channel, "channel");
		this.direction = direction;
		this.participantType = participantType;
		this.participantId = participantId;
		this.outcome = outcome;
		this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt");
		this.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
		this.recordedBy = Objects.requireNonNull(recordedBy, "recordedBy");
		this.summary = summary;
		this.statusHistoryEntryId = statusHistoryEntryId;
		this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public String getRecordType() {
		return Objects.requireNonNull(this.recordType, "recordType");
	}

	public UUID getRecordId() {
		return Objects.requireNonNull(this.recordId, "recordId");
	}

	public ContactChannel getChannel() {
		return Objects.requireNonNull(this.channel, "channel");
	}

	public @Nullable ContactDirection getDirection() {
		return this.direction;
	}

	public @Nullable ContactParticipantType getParticipantType() {
		return this.participantType;
	}

	public @Nullable UUID getParticipantId() {
		return this.participantId;
	}

	public @Nullable ContactOutcome getOutcome() {
		return this.outcome;
	}

	public Instant getOccurredAt() {
		return Objects.requireNonNull(this.occurredAt, "occurredAt");
	}

	public Instant getRecordedAt() {
		return Objects.requireNonNull(this.recordedAt, "recordedAt");
	}

	public UUID getRecordedBy() {
		return Objects.requireNonNull(this.recordedBy, "recordedBy");
	}

	public @Nullable String getSummary() {
		return this.summary;
	}

	public @Nullable UUID getStatusHistoryEntryId() {
		return this.statusHistoryEntryId;
	}

	@Override
	public String toString() {
		return "ContactEntity[id=" + getId() + ", recordType=" + this.recordType + ", channel=" + this.channel + "]";
	}

}
