package com.homeservice.api.shared.storage;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.jspecify.annotations.Nullable;

/** A row of {@code stored_file}. Internal: other modules see {@link StoredFile}. */
@Entity
@Table(name = "stored_file")
class StoredFileEntity {

	@Id
	private UUID id;

	@Column(name = "market_id", nullable = false, updatable = false)
	private UUID marketId;

	@Column(name = "owner_type", nullable = false, updatable = false)
	private String ownerType;

	@Column(name = "owner_id", nullable = false, updatable = false)
	private UUID ownerId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private FilePurpose purpose;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private FileClassification classification;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private FileStatus status;

	@Convert(converter = FileContentTypeConverter.class)
	@Column(name = "content_type", nullable = false)
	private FileContentType contentType;

	@Column(name = "size_bytes", nullable = false)
	private long sizeBytes;

	@Column(name = "checksum_sha256")
	private @Nullable String checksumSha256;

	@Column(name = "storage_key", nullable = false, updatable = false)
	private String storageKey;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "retention_until", nullable = false, updatable = false)
	private Instant retentionUntil;

	@Column(name = "deleted_at")
	private @Nullable Instant deletedAt;

	@Version
	private @Nullable Long version;

	/** For JPA only. */
	protected StoredFileEntity() {
	}

	/**
	 * A new file record. Until the content is validated, {@code contentType} and {@code sizeBytes}
	 * are the declared values and the checksum is unknown.
	 */
	StoredFileEntity(UUID id, NewFile file, FileContentType contentType, long sizeBytes, String storageKey,
			Instant createdAt, Instant retentionUntil) {
		this.id = id;
		this.marketId = file.marketId();
		this.ownerType = file.owner().type();
		this.ownerId = file.owner().id();
		this.purpose = file.purpose();
		this.classification = file.classification();
		this.status = FileStatus.PENDING;
		this.contentType = contentType;
		this.sizeBytes = sizeBytes;
		this.storageKey = storageKey;
		this.createdAt = createdAt;
		this.retentionUntil = retentionUntil;
	}

	void markAvailable(FileContentType detectedType, long actualSize, String sha256Hex) {
		this.status = FileStatus.AVAILABLE;
		this.contentType = detectedType;
		this.sizeBytes = actualSize;
		this.checksumSha256 = sha256Hex;
	}

	void markRejected(Instant now) {
		this.status = FileStatus.REJECTED;
		this.deletedAt = now;
	}

	void markDeleted(Instant now) {
		this.status = FileStatus.DELETED;
		this.deletedAt = now;
	}

	UUID id() {
		return this.id;
	}

	FileStatus status() {
		return this.status;
	}

	FileContentType contentType() {
		return this.contentType;
	}

	long sizeBytes() {
		return this.sizeBytes;
	}

	FilePurpose purpose() {
		return this.purpose;
	}

	String storageKey() {
		return this.storageKey;
	}

	@Nullable Instant deletedAt() {
		return this.deletedAt;
	}

	StoredFile toStoredFile() {
		boolean validated = this.status == FileStatus.AVAILABLE;
		return new StoredFile(this.id, this.marketId, new OwnerReference(this.ownerType, this.ownerId), this.purpose,
				this.classification, this.status, validated ? this.contentType : null,
				validated ? this.sizeBytes : null, this.checksumSha256, this.createdAt, this.retentionUntil,
				this.deletedAt);
	}

}
