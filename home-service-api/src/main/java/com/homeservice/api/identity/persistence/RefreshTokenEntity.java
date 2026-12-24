package com.homeservice.api.identity.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A single-use refresh token of a session, stored as the SHA-256 hash of its value. A refresh
 * marks it {@link Status#USED} and issues the next one. A used token presented again means it was
 * copied, so the session is revoked.
 */
@Entity
@Table(name = "refresh_tokens")
public class RefreshTokenEntity extends MarketScopedEntity {

	public enum Status {
		ACTIVE, USED, REVOKED
	}

	@Column(name = "session_id", nullable = false, updatable = false)
	private UUID sessionId;

	@Column(name = "token_hash", nullable = false, updatable = false)
	private String tokenHash;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "used_at")
	private @Nullable Instant usedAt;

	/** For JPA. */
	protected RefreshTokenEntity() {
		this.sessionId = new UUID(0, 0);
		this.tokenHash = "";
		this.status = Status.ACTIVE;
		this.expiresAt = Instant.EPOCH;
	}

	public RefreshTokenEntity(UUID sessionId, String tokenHash, Instant expiresAt) {
		this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
		this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash");
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
		this.status = Status.ACTIVE;
	}

	public void markUsed(Instant now) {
		if (status != Status.ACTIVE) {
			throw new IllegalStateException("The refresh token is " + status);
		}
		status = Status.USED;
		usedAt = now;
	}

	public void revoke() {
		if (status == Status.ACTIVE) {
			status = Status.REVOKED;
		}
	}

	public boolean isExpired(Instant now) {
		return !now.isBefore(expiresAt);
	}

	public UUID getSessionId() {
		return sessionId;
	}

	public Status getStatus() {
		return status;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	@Override
	public String toString() {
		return "RefreshToken[id=" + getId() + ", sessionId=" + sessionId + ", status=" + status + "]";
	}

}
