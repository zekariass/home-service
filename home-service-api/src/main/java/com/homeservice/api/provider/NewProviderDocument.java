package com.homeservice.api.provider;

import java.time.LocalDate;

import org.jspecify.annotations.Nullable;

/** A new document, before its files. The document number is sensitive: never log it. */
public record NewProviderDocument(ProviderDocumentKind kind, @Nullable String idTypeCode,
		@Nullable String documentNumber, @Nullable LocalDate issuedOn, @Nullable LocalDate expiresOn) {

	@Override
	public String toString() {
		return "NewProviderDocument[kind=" + kind + "]";
	}

}
