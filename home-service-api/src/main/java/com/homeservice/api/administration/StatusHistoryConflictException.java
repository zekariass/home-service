package com.homeservice.api.administration;

import java.util.UUID;

/**
 * Thrown by {@link StatusHistory#recordTransition} when a transition does not continue the
 * record's history: it does not start from the record's last recorded status, a record without
 * history is given a previous status, or another transaction recorded a transition of the same
 * record first. The caller's transaction must roll back; an API answers it as a conflict.
 * <p>
 * The message names the record type, ID and statuses, never the actor, so it is safe to log.
 */
public class StatusHistoryConflictException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final String recordType;

	private final UUID recordId;

	public StatusHistoryConflictException(String recordType, UUID recordId, String message, Throwable cause) {
		super(message, cause);
		this.recordType = recordType;
		this.recordId = recordId;
	}

	public StatusHistoryConflictException(String recordType, UUID recordId, String message) {
		super(message);
		this.recordType = recordType;
		this.recordId = recordId;
	}

	public String recordType() {
		return this.recordType;
	}

	public UUID recordId() {
		return this.recordId;
	}

}
