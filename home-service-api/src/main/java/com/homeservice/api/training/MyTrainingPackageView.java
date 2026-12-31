package com.homeservice.api.training;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A module's offline package (training.yaml MyTrainingModulePackage): one version in one language,
 * without answer keys, and a short-lived signed URL per media file. The URLs are secrets: never
 * log them; responses that carry them are sent with {@code Cache-Control: no-store}.
 */
public record MyTrainingPackageView(MyTrainingModuleContentView content, List<PackageFile> files, long totalBytes,
		Instant generatedAt) {

	/** A media file to download, with its signed GET URL for that one object. */
	public record PackageFile(UUID fileId, TrainingMediaKind kind, TrainingContentType contentType, long sizeBytes,
			String sha256, URI url, Instant urlExpiresAt) {

		@Override
		public String toString() {
			return "PackageFile[fileId=" + this.fileId + ", url=<redacted>]";
		}

	}

}
