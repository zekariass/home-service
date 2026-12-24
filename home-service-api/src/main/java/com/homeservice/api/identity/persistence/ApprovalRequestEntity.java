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

import com.homeservice.api.identity.ApprovalStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A maker-checker approval request (Design §9.2). The checker is never the maker. */
@Entity
@Table(name = "approval_requests")
public class ApprovalRequestEntity extends MarketScopedEntity {

	@Column(name = "action", nullable = false, updatable = false)
	private String action;

	@Column(name = "subject_type", nullable = false, updatable = false)
	private String subjectType;

	@Column(name = "subject_id", nullable = false, updatable = false)
	private UUID subjectId;

	@Column(name = "summary", nullable = false, updatable = false)
	private String summary;

	@Column(name = "required_permission", nullable = false, updatable = false)
	private String requiredPermission;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private ApprovalStatus status;

	@Column(name = "maker_id", nullable = false, updatable = false)
	private UUID makerId;

	@Column(name = "checker_id")
	private @Nullable UUID checkerId;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "decision_reason")
	private @Nullable String decisionReason;

	/** For JPA. */
	protected ApprovalRequestEntity() {
		this.action = "";
		this.subjectType = "";
		this.subjectId = new UUID(0, 0);
		this.summary = "";
		this.requiredPermission = "";
		this.status = ApprovalStatus.PENDING;
		this.makerId = new UUID(0, 0);
	}

	public ApprovalRequestEntity(String action, String subjectType, UUID subjectId, String summary,
			String requiredPermission, UUID makerId) {
		this.action = Objects.requireNonNull(action, "action");
		this.subjectType = Objects.requireNonNull(subjectType, "subjectType");
		this.subjectId = Objects.requireNonNull(subjectId, "subjectId");
		this.summary = Objects.requireNonNull(summary, "summary");
		this.requiredPermission = Objects.requireNonNull(requiredPermission, "requiredPermission");
		this.makerId = Objects.requireNonNull(makerId, "makerId");
		this.status = ApprovalStatus.PENDING;
	}

	/**
	 * Records the checker's decision. The service checks permission first; this guards the rules
	 * that hold whatever the caller: only a pending request is decided, and never by its maker.
	 */
	public void decide(boolean approve, UUID checkerId, @Nullable String reason, Instant now) {
		if (status != ApprovalStatus.PENDING) {
			throw new IllegalStateException("The approval request is " + status);
		}
		if (makerId.equals(checkerId)) {
			throw new IllegalArgumentException("The maker cannot decide their own request");
		}
		this.status = approve ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED;
		this.checkerId = checkerId;
		this.decisionReason = reason;
		this.decidedAt = now;
	}

	public boolean isPending() {
		return status == ApprovalStatus.PENDING;
	}

	public String getAction() {
		return action;
	}

	public String getSubjectType() {
		return subjectType;
	}

	public UUID getSubjectId() {
		return subjectId;
	}

	public String getSummary() {
		return summary;
	}

	public String getRequiredPermission() {
		return requiredPermission;
	}

	public ApprovalStatus getStatus() {
		return status;
	}

	public UUID getMakerId() {
		return makerId;
	}

	public @Nullable UUID getCheckerId() {
		return checkerId;
	}

	public @Nullable Instant getDecidedAt() {
		return decidedAt;
	}

	public @Nullable String getDecisionReason() {
		return decisionReason;
	}

}
