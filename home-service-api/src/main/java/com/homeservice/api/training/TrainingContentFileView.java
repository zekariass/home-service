package com.homeservice.api.training;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A content file of a module, without its storage key or a file name (training.yaml
 * TrainingContentFile). Content files arrive with P0.16's training file purpose (P1.T1c, Follow-ups):
 * until then a module has none.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrainingContentFileView(UUID id, TrainingContentFileStatus status, TrainingMediaKind kind,
		TrainingContentType contentType, long sizeBytes, String sha256, @Nullable Instant uploadedAt) {
}
