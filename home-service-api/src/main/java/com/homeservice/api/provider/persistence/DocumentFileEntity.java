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

import com.homeservice.api.provider.DocumentFileStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A file of a provider document. The content is in P0.16's private storage under
 * {@code storedFileId}; its ID is the one clients see.
 */
@Entity
@Table(name = "provider_document_files")
public class DocumentFileEntity extends MarketScopedEntity {

	@Column(name = "document_id", nullable = false, updatable = false)
	private UUID documentId;

	@Column(name = "stored_file_id", nullable = false, updatable = false)
	private UUID storedFileId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private DocumentFileStatus status;

	@Column(name = "content_type", nullable = false, updatable = false)
	private String contentType;

	@Column(name = "size_bytes", nullable = false, updatable = false)
	private long sizeBytes;

	@Column(name = "upload_expires_at", nullable = false, updatable = false)
	private Instant uploadExpiresAt;

	@Column(name = "uploaded_at")
	private @Nullable Instant uploadedAt;

	protected DocumentFileEntity() {
		this.documentId = new UUID(0, 0);
		this.storedFileId = new UUID(0, 0);
		this.status = DocumentFileStatus.PENDING;
		this.contentType = "";
		this.uploadExpiresAt = Instant.EPOCH;
	}

	public DocumentFileEntity(UUID documentId, UUID storedFileId, String contentType, long sizeBytes,
			Instant uploadExpiresAt) {
		this.documentId = Objects.requireNonNull(documentId, "documentId");
		this.storedFileId = Objects.requireNonNull(storedFileId, "storedFileId");
		this.status = DocumentFileStatus.PENDING;
		this.contentType = Objects.requireNonNull(contentType, "contentType");
		this.sizeBytes = sizeBytes;
		this.uploadExpiresAt = Objects.requireNonNull(uploadExpiresAt, "uploadExpiresAt");
	}

	public void markAvailable(Instant at) {
		this.status = DocumentFileStatus.AVAILABLE;
		this.uploadedAt = Objects.requireNonNull(at, "at");
	}

	public void markRejected() {
		this.status = DocumentFileStatus.REJECTED;
		this.uploadedAt = null;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getDocumentId() {
		return documentId;
	}

	public UUID getStoredFileId() {
		return storedFileId;
	}

	public DocumentFileStatus getStatus() {
		return status;
	}

	public String getContentType() {
		return contentType;
	}

	public long getSizeBytes() {
		return sizeBytes;
	}

	public Instant getUploadExpiresAt() {
		return uploadExpiresAt;
	}

	public @Nullable Instant getUploadedAt() {
		return uploadedAt;
	}

}
