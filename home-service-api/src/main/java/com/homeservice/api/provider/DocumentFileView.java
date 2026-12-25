package com.homeservice.api.provider;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** A file of a document, without its storage key or a name. */
public record DocumentFileView(UUID id, DocumentFileStatus status, @Nullable String contentType,
		@Nullable Long sizeBytes, @Nullable Instant uploadedAt) {
}
