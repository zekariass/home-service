package com.homeservice.api.shared.storage;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A presigned upload: the client sends the file with an HTTP {@code PUT} to {@code url.uri()},
 * with exactly the {@code requiredHeaders}, before {@code url.expiresAt()}. The file stays
 * {@link FileStatus#PENDING} and can't be downloaded until
 * {@link FileStorageService#completeUpload(UUID, UUID)} has checked its content.
 *
 * @param fileId the new file's ID
 * @param url the signed upload URL
 * @param requiredHeaders headers covered by the signature (content type, content length and, when
 * configured, server-side encryption). The upload fails if any is missing or different.
 */
public record UploadSlot(UUID fileId, PresignedUrl url, Map<String, List<String>> requiredHeaders) {

	public UploadSlot {
		requiredHeaders = Map.copyOf(requiredHeaders);
	}

}
