package com.homeservice.api.shared.storage;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The object storage port: a private bucket addressed by opaque keys. {@link S3ObjectStore} is
 * the S3-compatible adapter. Package-private on purpose: only {@link FileStorageService} may
 * presign URLs, so no caller can get one without passing the access policy.
 */
interface ObjectStore {

	/**
	 * Stores {@code content} under {@code key}, with server-side encryption when configured. The
	 * store verifies the SHA-256 checksum and fails the upload if it doesn't match.
	 */
	void put(String key, byte[] content, FileContentType contentType, byte[] sha256);

	/** The object's metadata, or empty if there is no object with this key. */
	Optional<ObjectMetadata> metadata(String key);

	/**
	 * The object's content, or empty if there is no object with this key.
	 * @throws ObjectTooLargeException if it is larger than {@code maxBytes}; nothing beyond that
	 * limit is read into memory
	 */
	Optional<byte[]> read(String key, long maxBytes);

	/** Deletes the object. Deleting a key that does not exist succeeds. */
	void delete(String key);

	/**
	 * A URL that downloads the object until it expires. The response is forced to
	 * {@code contentType}, served as an attachment named {@code downloadName}, and not cached.
	 */
	PresignedUrl presignGet(String key, Duration expiry, FileContentType contentType, String downloadName);

	/**
	 * A URL that uploads exactly {@code contentLength} bytes of {@code contentType}, whose SHA-256
	 * is {@code sha256}, to {@code key} until it expires. The checksum is part of the signature and
	 * the store verifies it, so the URL can only ever write that exact content: re-using it after
	 * the content was validated cannot replace it with something else.
	 */
	PresignedUpload presignPut(String key, Duration expiry, FileContentType contentType, long contentLength,
			byte[] sha256);

	/** What the store reports about an object. */
	record ObjectMetadata(long sizeBytes, String contentType, Optional<String> serverSideEncryption) {

	}

	/** A presigned upload URL and the headers its signature covers. */
	record PresignedUpload(PresignedUrl url, Map<String, List<String>> signedHeaders) {

	}

	/** The object exceeds the size the caller is prepared to read. */
	class ObjectTooLargeException extends RuntimeException {

		ObjectTooLargeException() {
			super("Object exceeds the maximum size to read");
		}

	}

}
