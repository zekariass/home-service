package com.homeservice.api.provider.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderDocumentStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A provider's document (Design §7.2, §7.3): its metadata and review. The document number, notes
 * and messages are sensitive or internal and never logged; {@link #toString()} shows only the ID.
 */
@Entity
@Table(name = "provider_documents")
public class ProviderDocumentEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, updatable = false)
	private ProviderDocumentKind kind;

	@Column(name = "id_type_code", updatable = false)
	private @Nullable String idTypeCode;

	@Column(name = "document_number")
	private @Nullable String documentNumber;

	@Column(name = "issued_on")
	private @Nullable LocalDate issuedOn;

	@Column(name = "expires_on")
	private @Nullable LocalDate expiresOn;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private ProviderDocumentStatus status;

	@Enumerated(EnumType.STRING)
	@Column(name = "created_by_type", nullable = false, updatable = false)
	private ProviderActor.@Nullable Type createdByType;

	@Column(name = "created_by_staff_id", updatable = false)
	private @Nullable UUID createdByStaffId;

	@Column(name = "submitted_at")
	private @Nullable Instant submittedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "reviewed_by_type")
	private ProviderActor.@Nullable Type reviewedByType;

	@Column(name = "reviewed_by_staff_id")
	private @Nullable UUID reviewedByStaffId;

	@Column(name = "reviewed_at")
	private @Nullable Instant reviewedAt;

	@Column(name = "review_note")
	private @Nullable String reviewNote;

	@Column(name = "message_to_provider")
	private @Nullable String messageToProvider;

	@Column(name = "expiry_warning_at")
	private @Nullable Instant expiryWarningAt;

	protected ProviderDocumentEntity() {
		this.providerId = new UUID(0, 0);
		this.kind = ProviderDocumentKind.IDENTITY_DOCUMENT;
		this.status = ProviderDocumentStatus.AWAITING_FILES;
	}

	public ProviderDocumentEntity(UUID providerId, ProviderDocumentKind kind, @Nullable String idTypeCode,
			@Nullable String documentNumber, @Nullable LocalDate issuedOn, @Nullable LocalDate expiresOn,
			ProviderActor createdBy) {
		if ((kind == ProviderDocumentKind.IDENTITY_DOCUMENT) != (idTypeCode != null)) {
			throw new IllegalArgumentException("An ID type is required for identity documents only");
		}
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.kind = kind;
		this.idTypeCode = idTypeCode;
		this.documentNumber = documentNumber;
		this.issuedOn = issuedOn;
		this.expiresOn = expiresOn;
		this.status = ProviderDocumentStatus.AWAITING_FILES;
		this.createdByType = createdBy.type();
		this.createdByStaffId = createdBy.staffId();
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/** Moves to a new status. Call only with a transition's result. */
	public void changeStatus(ProviderDocumentStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	public void submit(Instant at) {
		this.submittedAt = Objects.requireNonNull(at, "at");
	}

	/** Records a decision on the document: verification, rejection, withdrawal or revocation. */
	public void review(ProviderActor by, Instant at, @Nullable String note, @Nullable String messageToProvider) {
		this.reviewedByType = by.type();
		this.reviewedByStaffId = by.staffId();
		this.reviewedAt = Objects.requireNonNull(at, "at");
		this.reviewNote = note;
		this.messageToProvider = messageToProvider;
	}

	public void changeDates(@Nullable LocalDate issuedOn, @Nullable LocalDate expiresOn) {
		this.issuedOn = issuedOn;
		this.expiresOn = expiresOn;
	}

	public void warnAt(@Nullable Instant at) {
		this.expiryWarningAt = at;
	}

	public UUID getProviderId() {
		return providerId;
	}

	public ProviderDocumentKind getKind() {
		return kind;
	}

	public @Nullable String getIdTypeCode() {
		return idTypeCode;
	}

	public @Nullable String getDocumentNumber() {
		return documentNumber;
	}

	public @Nullable LocalDate getIssuedOn() {
		return issuedOn;
	}

	public @Nullable LocalDate getExpiresOn() {
		return expiresOn;
	}

	public ProviderDocumentStatus getStatus() {
		return status;
	}

	public ProviderActor getCreatedBy() {
		return ActorColumns.of(createdByType, createdByStaffId);
	}

	public @Nullable Instant getSubmittedAt() {
		return submittedAt;
	}

	public @Nullable ProviderActor getReviewedBy() {
		return ActorColumns.ofNullable(reviewedByType, reviewedByStaffId);
	}

	public @Nullable Instant getReviewedAt() {
		return reviewedAt;
	}

	public @Nullable String getReviewNote() {
		return reviewNote;
	}

	public @Nullable String getMessageToProvider() {
		return messageToProvider;
	}

	public @Nullable Instant getExpiryWarningAt() {
		return expiryWarningAt;
	}

	@Override
	public String toString() {
		return "ProviderDocumentEntity[id=" + getId() + "]";
	}

}
