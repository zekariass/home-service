package com.homeservice.api.markets.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A super admin's request to take a DRAFT market live, decided by the owner account
 * (markets.yaml, GO-LIVE; Plan D16). Status changes go through the markets module's transition
 * table; this entity only stores their outcome.
 */
@Entity
@Table(name = "go_live_requests")
public class GoLiveRequestEntity extends MarketScopedEntity {

	public enum Status {

		PENDING, APPROVED, REJECTED, WITHDRAWN

	}

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "requested_by", nullable = false, updatable = false)
	private @Nullable UUID requestedBy;

	@Column(name = "requested_at", nullable = false, updatable = false)
	private @Nullable Instant requestedAt;

	@Column(name = "note", updatable = false)
	private @Nullable String note;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "pack_fingerprint", nullable = false, length = 64, updatable = false)
	private String packFingerprint;

	@Column(name = "decided_by")
	private @Nullable UUID decidedBy;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "decision_reason")
	private @Nullable String decisionReason;

	@Column(name = "withdrawn_by")
	private @Nullable UUID withdrawnBy;

	@Column(name = "withdrawn_at")
	private @Nullable Instant withdrawnAt;

	@Column(name = "withdrawal_reason")
	private @Nullable String withdrawalReason;

	protected GoLiveRequestEntity() {
		this.status = Status.PENDING;
		this.packFingerprint = "";
	}

	public GoLiveRequestEntity(UUID requestedBy, Instant requestedAt, @Nullable String note, String packFingerprint) {
		this.status = Status.PENDING;
		this.requestedBy = Objects.requireNonNull(requestedBy, "requestedBy");
		this.requestedAt = Objects.requireNonNull(requestedAt, "requestedAt");
		this.note = note;
		this.packFingerprint = Objects.requireNonNull(packFingerprint, "packFingerprint");
	}

	public Status getStatus() {
		return status;
	}

	public UUID getRequestedBy() {
		return Objects.requireNonNull(requestedBy, "requestedBy");
	}

	public Instant getRequestedAt() {
		return Objects.requireNonNull(requestedAt, "requestedAt");
	}

	public @Nullable String getNote() {
		return note;
	}

	public String getPackFingerprint() {
		return packFingerprint;
	}

	public @Nullable UUID getDecidedBy() {
		return decidedBy;
	}

	public @Nullable Instant getDecidedAt() {
		return decidedAt;
	}

	public @Nullable String getDecisionReason() {
		return decisionReason;
	}

	public @Nullable UUID getWithdrawnBy() {
		return withdrawnBy;
	}

	public @Nullable Instant getWithdrawnAt() {
		return withdrawnAt;
	}

	public @Nullable String getWithdrawalReason() {
		return withdrawalReason;
	}

	/** Stores an APPROVED or REJECTED decision the transition table allowed. */
	public void decided(Status outcome, UUID decidedBy, Instant decidedAt, @Nullable String reason) {
		if (outcome != Status.APPROVED && outcome != Status.REJECTED) {
			throw new IllegalArgumentException("A decision approves or rejects");
		}
		this.status = outcome;
		this.decidedBy = Objects.requireNonNull(decidedBy, "decidedBy");
		this.decidedAt = Objects.requireNonNull(decidedAt, "decidedAt");
		this.decisionReason = reason;
	}

	/** Stores a withdrawal the transition table allowed. */
	public void withdrawn(UUID withdrawnBy, Instant withdrawnAt, String reason) {
		this.status = Status.WITHDRAWN;
		this.withdrawnBy = Objects.requireNonNull(withdrawnBy, "withdrawnBy");
		this.withdrawnAt = Objects.requireNonNull(withdrawnAt, "withdrawnAt");
		this.withdrawalReason = Objects.requireNonNull(reason, "reason");
	}

}
