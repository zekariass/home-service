package com.homeservice.api.provider;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A provider's document as staff see it, with the document number left out when the caller may
 * not see it ({@code withheld}). Sensitive: never log it.
 */
public record ProviderDocumentView(UUID id, UUID providerId, String providerReference, ProviderDocumentKind kind,
		@Nullable String idTypeCode, @Nullable String documentNumber, @Nullable LocalDate issuedOn,
		@Nullable LocalDate expiresOn, ProviderDocumentStatus status, List<DocumentFileView> files,
		ProviderActor createdBy, Instant createdAt, @Nullable Instant submittedAt, @Nullable ProviderActor reviewedBy,
		@Nullable Instant reviewedAt, @Nullable String reviewNote, @Nullable String messageToProvider,
		@Nullable Instant expiryWarningAt, List<WithheldSection> withheld, long lockVersion) {

	@Override
	public String toString() {
		return "ProviderDocumentView[id=" + id + "]";
	}

}
