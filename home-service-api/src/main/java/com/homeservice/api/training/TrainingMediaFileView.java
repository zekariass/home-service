package com.homeservice.api.training;

import java.util.UUID;

/**
 * A media file's metadata as the provider app sees it, without a URL (training.yaml
 * MyTrainingMediaFile). The app checks a downloaded file's SHA-256.
 */
public record TrainingMediaFileView(UUID fileId, TrainingMediaKind kind, TrainingContentType contentType,
		long sizeBytes, String sha256) {
}
