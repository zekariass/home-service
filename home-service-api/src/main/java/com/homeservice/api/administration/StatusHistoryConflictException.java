package com.homeservice.api.administration;

import java.util.UUID;

import com.homeservice.api.shared.persistence.ConcurrentChangeConflict;

/**
 * Thrown by {@link StatusHistory#recordTransition} when a transition does not continue the
 * record's history: it does not start from the record's last recorded status (usually a stale
 * read that lost a race), or another transaction recorded a transition of the same record first.
 * A record without history that is given a previous status is a caller bug, not a conflict, and
 * gets an {@code IllegalStateException} instead. The caller's transaction must roll back; the API answers it, like an
 * optimistic-locking failure, with the 409 concurrent-change problem
 * ({@link ConcurrentChangeConflict}), unless the caller turns it into its own exception.
 * <p>
 * The message names the record type, ID and statuses, never the actor, so it is safe to log.
 */
public class StatusHistoryConflictException extends RuntimeException implements ConcurrentChangeConflict {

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
