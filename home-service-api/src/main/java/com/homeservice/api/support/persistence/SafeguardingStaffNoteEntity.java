package com.homeservice.api.support.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A safeguarding staff note (support.yaml SafeguardingStaffNote): free text a staff member gave with
 * an action. Personal data: never logged, and {@link #toString} leaves the text out.
 */
@Entity
@Table(name = "safeguarding_staff_notes")
public class SafeguardingStaffNoteEntity extends MarketScopedEntity {

	@Column(name = "record_type", nullable = false, updatable = false)
	private String recordType;

	@Column(name = "record_id", nullable = false, updatable = false)
	private UUID recordId;

	@Column(name = "kind", nullable = false, updatable = false)
	private String kind;

	@Column(name = "text", nullable = false)
	private String text;

	@Column(name = "staff_id", nullable = false, updatable = false)
	private UUID staffId;

	@Column(name = "written_at", nullable = false, updatable = false)
	private Instant writtenAt;

	protected SafeguardingStaffNoteEntity() {
	}

	public SafeguardingStaffNoteEntity(String recordType, UUID recordId, String kind, String text, UUID staffId,
			Instant writtenAt) {
		this.recordType = recordType;
		this.recordId = recordId;
		this.kind = kind;
		this.text = text;
		this.staffId = staffId;
		this.writtenAt = writtenAt;
	}

	public UUID id() {
		return Objects.requireNonNull(getId());
	}

	public String getRecordType() {
		return recordType;
	}

	public UUID getRecordId() {
		return recordId;
	}

	public String getKind() {
		return kind;
	}

	public String getText() {
		return text;
	}

	public UUID getStaffId() {
		return staffId;
	}

	public Instant getWrittenAt() {
		return writtenAt;
	}

	@Override
	public String toString() {
		return "SafeguardingStaffNoteEntity[id=" + getId() + ", kind=" + this.kind + ", text=<redacted>]";
	}

}
