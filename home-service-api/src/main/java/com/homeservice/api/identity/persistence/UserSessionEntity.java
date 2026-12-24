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
 * A signed-in device of an account (Design §15.10: sessions are bound to a device). It is the
 * family of the account's rotating refresh tokens on that device: revoking it ends all of them,
 * and the access tokens issued in it stop being accepted.
 */
@Entity
@Table(name = "user_sessions")
public class UserSessionEntity extends MarketScopedEntity {

	public enum Status {
		ACTIVE, REVOKED
	}

	public enum RevocationReason {
		SIGNED_OUT, REFRESH_TOKEN_REUSED, DEVICE_MISMATCH, REPLACED, ACCOUNT_DISABLED
	}

	@Column(name = "account_id", nullable = false, updatable = false)
	private UUID accountId;

	@Column(name = "device_id", nullable = false, updatable = false)
	private String deviceId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Enumerated(EnumType.STRING)
	@Column(name = "revocation_reason")
	private @Nullable RevocationReason revocationReason;

	@Column(name = "revoked_at")
	private @Nullable Instant revokedAt;

	@Column(name = "authenticated_at", nullable = false)
	private Instant authenticatedAt;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	/** For JPA. */
	protected UserSessionEntity() {
		this.accountId = new UUID(0, 0);
		this.deviceId = "";
		this.status = Status.ACTIVE;
		this.authenticatedAt = Instant.EPOCH;
		this.expiresAt = Instant.EPOCH;
	}

	public UserSessionEntity(UUID accountId, String deviceId, Instant authenticatedAt, Instant expiresAt) {
		this.accountId = Objects.requireNonNull(accountId, "accountId");
		this.deviceId = Objects.requireNonNull(deviceId, "deviceId");
		this.authenticatedAt = Objects.requireNonNull(authenticatedAt, "authenticatedAt");
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
		this.status = Status.ACTIVE;
	}

	public boolean isActive(Instant now) {
		return status == Status.ACTIVE && now.isBefore(expiresAt);
	}

	/** Ends the session. Revoking a revoked session keeps the first reason. */
	public void revoke(RevocationReason reason, Instant now) {
		if (status == Status.REVOKED) {
			return;
		}
		status = Status.REVOKED;
		revocationReason = Objects.requireNonNull(reason, "reason");
		revokedAt = now;
	}

	/** The user proved who they are again (step-up). */
	public void markVerified(Instant now) {
		authenticatedAt = now;
	}

	public UUID getAccountId() {
		return accountId;
	}

	public String getDeviceId() {
		return deviceId;
	}

	public Status getStatus() {
		return status;
	}

	public @Nullable RevocationReason getRevocationReason() {
		return revocationReason;
	}

	public Instant getAuthenticatedAt() {
		return authenticatedAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	@Override
	public String toString() {
		return "UserSession[id=" + getId() + ", status=" + status + ", revocationReason=" + revocationReason + "]";
	}

}
