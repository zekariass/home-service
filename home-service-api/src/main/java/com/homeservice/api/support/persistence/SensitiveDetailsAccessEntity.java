package com.homeservice.api.support.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One entry of the access log of sensitive household details (support.yaml
 * SensitiveDetailsAccessEntry). Append-only: written once, never changed; the database rejects
 * UPDATE, DELETE and TRUNCATE. IDs and codes only.
 */
@Entity
@Table(name = "sensitive_details_accesses")
public class SensitiveDetailsAccessEntity extends MarketScopedEntity {

	@Column(name = "occurred_at", nullable = false, updatable = false)
	private Instant occurredAt;

	@Column(name = "accessor_type", nullable = false, updatable = false)
	private String accessorType;

	@Column(name = "accessor_id", nullable = false, updatable = false)
	private UUID accessorId;

	@Column(name = "basis_kind", nullable = false, updatable = false)
	private String basisKind;

	@Column(name = "basis_permission", updatable = false)
	private @Nullable String basisPermission;

	@Column(name = "basis_assignment_id", updatable = false)
	private @Nullable UUID basisAssignmentId;

	@Column(name = "customer_id", nullable = false, updatable = false)
	private UUID customerId;

	@Column(name = "record_type", nullable = false, updatable = false)
	private String recordType;

	@Column(name = "record_id", nullable = false, updatable = false)
	private UUID recordId;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "sections", nullable = false, updatable = false)
	private List<String> sections = new ArrayList<>();

	@Column(name = "classification", nullable = false, updatable = false)
	private String classification;

	@Column(name = "purpose", nullable = false, updatable = false)
	private String purpose;

	@Column(name = "operation_id", nullable = false, updatable = false)
	private String operationId;

	@Column(name = "outcome", nullable = false, updatable = false)
	private String outcome;

	@Column(name = "correlation_id", nullable = false, updatable = false)
	private String correlationId;

	protected SensitiveDetailsAccessEntity() {
	}

	public SensitiveDetailsAccessEntity(Instant occurredAt, String accessorType, UUID accessorId, String basisKind,
			@Nullable String basisPermission, @Nullable UUID basisAssignmentId, UUID customerId, String recordType,
			UUID recordId, List<String> sections, String classification, String purpose, String operationId,
			String outcome, String correlationId) {
		this.occurredAt = occurredAt;
		this.accessorType = accessorType;
		this.accessorId = accessorId;
		this.basisKind = basisKind;
		this.basisPermission = basisPermission;
		this.basisAssignmentId = basisAssignmentId;
		this.customerId = customerId;
		this.recordType = recordType;
		this.recordId = recordId;
		this.sections = new ArrayList<>(sections);
		this.classification = classification;
		this.purpose = purpose;
		this.operationId = operationId;
		this.outcome = outcome;
		this.correlationId = correlationId;
	}

	public UUID id() {
		return Objects.requireNonNull(getId());
	}

	public Instant getOccurredAt() {
		return occurredAt;
	}

	public String getAccessorType() {
		return accessorType;
	}

	public UUID getAccessorId() {
		return accessorId;
	}

	public String getBasisKind() {
		return basisKind;
	}

	public @Nullable String getBasisPermission() {
		return basisPermission;
	}

	public @Nullable UUID getBasisAssignmentId() {
		return basisAssignmentId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public String getRecordType() {
		return recordType;
	}

	public UUID getRecordId() {
		return recordId;
	}

	public List<String> getSections() {
		return List.copyOf(sections);
	}

	public String getClassification() {
		return classification;
	}

	public String getPurpose() {
		return purpose;
	}

	public String getOperationId() {
		return operationId;
	}

	public String getOutcome() {
		return outcome;
	}

	public String getCorrelationId() {
		return correlationId;
	}

}
