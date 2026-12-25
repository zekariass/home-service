package com.homeservice.api.provider;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A new document file and the presigned PUT to upload it with. The URL is a secret: never log it.
 */
public record FileUploadView(DocumentFileView file, URI url, Map<String, List<String>> headers, Instant expiresAt) {

	@Override
	public String toString() {
		return "FileUploadView[file=" + file.id() + "]";
	}

}
