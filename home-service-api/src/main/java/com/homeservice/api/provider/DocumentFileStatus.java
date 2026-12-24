package com.homeservice.api.provider;

/**
 * A document file's state. PENDING: the upload URL was issued, the content not checked yet.
 * AVAILABLE: the content passed the checks. REJECTED: it failed them and was deleted.
 */
public enum DocumentFileStatus {

	PENDING,

	AVAILABLE,

	REJECTED

}
