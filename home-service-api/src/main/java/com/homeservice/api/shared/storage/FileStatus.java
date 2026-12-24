package com.homeservice.api.shared.storage;

/** Where a stored file is in its life. */
public enum FileStatus {

	/** A presigned upload URL was issued; the content has not been checked yet. */
	PENDING,

	/** The content passed validation and can be downloaded. */
	AVAILABLE,

	/** The content failed validation. The object was deleted. */
	REJECTED,

	/** The file was deleted, on request or because its retention period ended. */
	DELETED

}
