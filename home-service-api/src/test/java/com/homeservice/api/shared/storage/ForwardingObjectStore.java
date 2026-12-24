package com.homeservice.api.shared.storage;

import java.time.Duration;
import java.util.Optional;

/** Delegates to a real store; tests override a method to inject a failure or a concurrent change. */
class ForwardingObjectStore implements ObjectStore {

	private final ObjectStore delegate;

	ForwardingObjectStore(ObjectStore delegate) {
		this.delegate = delegate;
	}

	@Override
	public void put(String key, byte[] content, FileContentType contentType, byte[] sha256) {
		this.delegate.put(key, content, contentType, sha256);
	}

	@Override
	public Optional<ObjectMetadata> metadata(String key) {
		return this.delegate.metadata(key);
	}

	@Override
	public Optional<byte[]> read(String key, long maxBytes) {
		return this.delegate.read(key, maxBytes);
	}

	@Override
	public void delete(String key) {
		this.delegate.delete(key);
	}

	@Override
	public PresignedUrl presignGet(String key, Duration expiry, FileContentType contentType, String downloadName) {
		return this.delegate.presignGet(key, expiry, contentType, downloadName);
	}

	@Override
	public PresignedUpload presignPut(String key, Duration expiry, FileContentType contentType, long contentLength,
			byte[] sha256) {
		return this.delegate.presignPut(key, expiry, contentType, contentLength, sha256);
	}

}
