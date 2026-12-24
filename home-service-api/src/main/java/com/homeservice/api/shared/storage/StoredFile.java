package com.homeservice.api.shared.storage;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A stored file's metadata. The storage key is not part of it: other modules never address
 * objects directly.
 *
 * @param id the file's ID
 * @param marketId the market the file belongs to
 * @param owner the record the file belongs to
 * @param purpose what the file is for
 * @param classification how sensitive the content is
 * @param status where the file is in its life
 * @param contentType the type detected from the bytes; {@code null} until validated
 * @param sizeBytes the size in bytes; {@code null} until validated
 * @param sha256 the SHA-256 checksum of the content, lower-case hex: the client's declaration
 * while pending, verified against the content once available
 * @param createdAt when the file record was created
 * @param retentionUntil when the file is due for deletion
 * @param deletedAt when the object was deleted, if it was
 */
public record StoredFile(UUID id, UUID marketId, OwnerReference owner, FilePurpose purpose,
		FileClassification classification, FileStatus status, @Nullable FileContentType contentType,
		@Nullable Long sizeBytes, @Nullable String sha256, Instant createdAt, Instant retentionUntil,
		@Nullable Instant deletedAt) {

}
