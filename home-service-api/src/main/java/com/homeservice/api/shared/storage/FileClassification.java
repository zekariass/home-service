package com.homeservice.api.shared.storage;

/**
 * How sensitive a file's content is (Design §15.5). The classification sets the file's retention
 * period and how strictly access to it is controlled. Declared in increasing order of
 * sensitivity.
 */
public enum FileClassification {

	/** Ordinary content, for example a completion photo of a cleaned kitchen. */
	NORMAL,

	/** Personal documents: identity documents, police clearances, health certificates. */
	SENSITIVE,

	/**
	 * Content about children or elderly people (Design §12.2, §12.4): visible only to the
	 * assigned provider and authorised staff, and every access is logged.
	 */
	CHILD_OR_ELDERLY;

	/** Whether this classification is at least as strict as {@code other}. */
	public boolean isAtLeast(FileClassification other) {
		return compareTo(other) >= 0;
	}

	/** Whether every request for a download URL must be recorded as an access event. */
	public boolean isAccessRecorded() {
		return this != NORMAL;
	}

}
