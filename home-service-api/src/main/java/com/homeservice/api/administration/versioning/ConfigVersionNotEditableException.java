package com.homeservice.api.administration.versioning;

import java.util.UUID;

import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;

/**
 * Thrown when a version that is not a draft is edited. Published versions are immutable: change
 * them by creating a new draft and publishing it.
 */
public class ConfigVersionNotEditableException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final UUID versionId;

	private final Status status;

	public ConfigVersionNotEditableException(UUID versionId, Status status) {
		super("Config version %s is %s and can no longer be edited: create a new draft instead".formatted(versionId,
				status));
		this.versionId = versionId;
		this.status = status;
	}

	public UUID versionId() {
		return this.versionId;
	}

	public Status status() {
		return this.status;
	}

}
