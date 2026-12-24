package com.homeservice.api.shared.storage;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A row of {@code stored_files}. Internal: other modules see {@link StoredFile}.
 * <p>
 * Market-scoped: queries see only the current market's files, and a new file belongs to the
 * current market. The ID (UUIDv7), version and {@code created_at} come from the base class.
 */
@Entity
@Table(name = "stored_files")
class StoredFileEntity extends MarketScopedEntity {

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

	@Column(name = "retention_until", nullable = false, updatable = false)
	private Instant retentionUntil;

	@Column(name = "deleted_at")
	private @Nullable Instant deletedAt;

	/** For JPA. */
	protected StoredFileEntity() {
		this.ownerType = "";
		this.ownerId = new UUID(0L, 0L);
		this.purpose = FilePurpose.COMPLETION_PHOTO;
		this.classification = FileClassification.CHILD_OR_ELDERLY;
		this.status = FileStatus.PENDING;
		this.contentType = FileContentType.PDF;
		this.storageKey = "";
		this.retentionUntil = Instant.EPOCH;
	}

	/**
	 * A new pending file. Until the content is validated, {@code contentType} and
	 * {@code sizeBytes} are the declared values and the checksum is unknown.
	 */
	StoredFileEntity(NewFile file, FileContentType contentType, long sizeBytes, String storageKey,
			Instant retentionUntil) {
		this.ownerType = file.owner().type();
		this.ownerId = file.owner().id();
		this.purpose = file.purpose();
		this.classification = file.classification();
		this.status = FileStatus.PENDING;
		this.contentType = Objects.requireNonNull(contentType, "contentType");
		this.sizeBytes = sizeBytes;
		this.storageKey = Objects.requireNonNull(storageKey, "storageKey");
		this.retentionUntil = Objects.requireNonNull(retentionUntil, "retentionUntil");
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

	/** Only for a saved entity, which has its ID, market and creation time. */
	StoredFile toStoredFile() {
		boolean validated = this.status == FileStatus.AVAILABLE;
		return new StoredFile(Objects.requireNonNull(getId(), "id"), Objects.requireNonNull(getMarketId(), "marketId"),
				new OwnerReference(this.ownerType, this.ownerId), this.purpose, this.classification, this.status,
				validated ? this.contentType : null, validated ? this.sizeBytes : null, this.checksumSha256,
				Objects.requireNonNull(getCreatedAt(), "createdAt"), this.retentionUntil, this.deletedAt);
	}

}
