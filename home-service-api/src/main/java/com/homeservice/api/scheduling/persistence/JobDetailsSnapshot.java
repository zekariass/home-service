package com.homeservice.api.scheduling.persistence;

import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import org.jspecify.annotations.Nullable;

/**
 * What an agreement's job is, as it was when the agreement was made (Plan P1.SL2): the service,
 * variant and risk-tier codes, the recipient's first name, the customer's notes, and when it was
 * taken. Immutable: the columns are never updated, and the database rejects a change. An agreement
 * without one has all its columns NULL, which JPA reads as no snapshot.
 * <p>
 * Personal data (Design §7.2): the first name and the notes. The module never logs them.
 * {@link #toString} leaves them out.
 */
@Embeddable
public class JobDetailsSnapshot {

	@Column(name = "service_code", updatable = false)
	private String serviceCode;

	@Column(name = "variant_code", updatable = false)
	private String variantCode;

	@Column(name = "risk_tier_code", updatable = false)
	private String riskTierCode;

	@Column(name = "recipient_first_name", updatable = false)
	private @Nullable String recipientFirstName;

	@Column(name = "customer_notes", updatable = false)
	private @Nullable String customerNotes;

	@Column(name = "job_details_taken_at", updatable = false)
	private Instant takenAt;

	/** For JPA. */
	protected JobDetailsSnapshot() {
		this.serviceCode = "";
		this.variantCode = "";
		this.riskTierCode = "";
		this.takenAt = Instant.EPOCH;
	}

	/**
	 * @param serviceCode the catalogue code of the service
	 * @param variantCode the catalogue code of its variant
	 * @param riskTierCode the catalogue code of the service's risk tier now
	 * @param recipientFirstName the recipient's first name, or null
	 * @param customerNotes the customer's notes, or null
	 * @param takenAt when the snapshot was taken
	 */
	public JobDetailsSnapshot(String serviceCode, String variantCode, String riskTierCode,
			@Nullable String recipientFirstName, @Nullable String customerNotes, Instant takenAt) {
		this.serviceCode = Objects.requireNonNull(serviceCode, "serviceCode");
		this.variantCode = Objects.requireNonNull(variantCode, "variantCode");
		this.riskTierCode = Objects.requireNonNull(riskTierCode, "riskTierCode");
		this.recipientFirstName = recipientFirstName;
		this.customerNotes = customerNotes;
		this.takenAt = Objects.requireNonNull(takenAt, "takenAt");
	}

	public String getServiceCode() {
		return this.serviceCode;
	}

	public String getVariantCode() {
		return this.variantCode;
	}

	public String getRiskTierCode() {
		return this.riskTierCode;
	}

	/** Personal data. */
	public @Nullable String getRecipientFirstName() {
		return this.recipientFirstName;
	}

	/** Personal data. */
	public @Nullable String getCustomerNotes() {
		return this.customerNotes;
	}

	public Instant getTakenAt() {
		return this.takenAt;
	}

	/** Leaves out the first name and the notes, which are personal data. */
	@Override
	public String toString() {
		return "JobDetailsSnapshot[serviceCode=" + this.serviceCode + ", variantCode=" + this.variantCode
				+ ", riskTierCode=" + this.riskTierCode + ", recipientFirstName="
				+ ((this.recipientFirstName != null) ? "[redacted]" : "none") + ", customerNotes="
				+ ((this.customerNotes != null) ? "[redacted]" : "none") + ", takenAt=" + this.takenAt + "]";
	}

}
