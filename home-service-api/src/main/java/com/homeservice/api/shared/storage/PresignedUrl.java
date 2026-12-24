package com.homeservice.api.shared.storage;

import java.net.URI;
import java.time.Instant;

/**
 * A short-lived signed URL. Treat it like a password: never log it, and hand it only to the
 * client that asked for it.
 *
 * @param uri the signed URL
 * @param expiresAt when the storage service stops accepting it
 */
public record PresignedUrl(URI uri, Instant expiresAt) {

	@Override
	public String toString() {
		return "PresignedUrl[uri=<redacted>, expiresAt=" + this.expiresAt + "]";
	}

}
