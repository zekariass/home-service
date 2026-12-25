package com.homeservice.api.provider;

/** What a client states about a file before uploading it (P0.16): no file name. */
public record FileDeclaration(String contentType, long sizeBytes, String sha256) {
}
