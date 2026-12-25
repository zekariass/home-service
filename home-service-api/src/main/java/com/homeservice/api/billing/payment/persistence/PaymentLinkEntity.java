package com.homeservice.api.billing.payment.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.PaymentLinkOrigin;
import com.homeservice.api.billing.PaymentLinkRevocationReason;
import com.homeservice.api.billing.PaymentLinkStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A payment link: a signed, expiring credential for the checkout of one invoice (contract
 * {@code billing.yaml}, "PAYMENT-LINK TOKEN"). Holds only the token's HMAC under a server key, with
 * the key's ID, never the token. The status changes only through the link's transition table.
 */
@Entity
@Table(name = "payment_links")
@DynamicUpdate
public class PaymentLinkEntity extends MarketScopedEntity {

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private PaymentLinkStatus status;

	@Enumerated(EnumType.STRING)
	@Column(name = "origin", nullable = false, length = 20, updatable = false)
	private PaymentLinkOrigin origin;

	@Column(name = "created_by_staff_user_id", updatable = false)
	private @Nullable UUID createdByStaffUserId;

	@Column(name = "token_key_id", nullable = false, length = 40, updatable = false)
	private String tokenKeyId;

	@Column(name = "token_hash", nullable = false, updatable = false)
	private byte[] tokenHash;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "last_opened_at", insertable = false, updatable = false)
	private @Nullable Instant lastOpenedAt;

	@Column(name = "revoked_at")
	private @Nullable Instant revokedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "revocation_reason", length = 30)
	private @Nullable PaymentLinkRevocationReason revocationReason;

	/** For JPA. */
	protected PaymentLinkEntity() {
		this.invoiceId = new UUID(0, 0);
		this.status = PaymentLinkStatus.ACTIVE;
		this.origin = PaymentLinkOrigin.STAFF;
		this.tokenKeyId = "";
		this.tokenHash = new byte[0];
		this.expiresAt = Instant.EPOCH;
	}

	/**
	 * @param createdByStaffUserId the staff user, for a {@link PaymentLinkOrigin#STAFF} link only
	 * @param tokenKeyId the ID of the server key the token's HMAC is computed with
	 * @param tokenHash the token's HMAC-SHA256 (32 bytes)
	 */
	public PaymentLinkEntity(UUID invoiceId, PaymentLinkOrigin origin, @Nullable UUID createdByStaffUserId,
			String tokenKeyId, byte[] tokenHash, Instant expiresAt) {
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		this.origin = Objects.requireNonNull(origin, "origin");
		if ((origin == PaymentLinkOrigin.STAFF) != (createdByStaffUserId != null)) {
			throw new IllegalArgumentException("A staff link names its staff user, and only a staff link");
		}
		this.createdByStaffUserId = createdByStaffUserId;
		this.tokenKeyId = Objects.requireNonNull(tokenKeyId, "tokenKeyId");
		if (tokenHash.length != 32) {
			throw new IllegalArgumentException("A token hash is an HMAC-SHA256");
		}
		this.tokenHash = tokenHash.clone();
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
		this.status = PaymentLinkStatus.ACTIVE;
	}

	/** Stores the result of a transition of the link table. */
	public void moveTo(PaymentLinkStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** Staff revoked it (with the link table's {@code REVOKE}). */
	public void recordRevocation(Instant at, PaymentLinkRevocationReason reason) {
		this.revokedAt = Objects.requireNonNull(at, "at");
		this.revocationReason = Objects.requireNonNull(reason, "reason");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getInvoiceId() {
		return this.invoiceId;
	}

	public PaymentLinkStatus getStatus() {
		return this.status;
	}

	public PaymentLinkOrigin getOrigin() {
		return this.origin;
	}

	public @Nullable UUID getCreatedByStaffUserId() {
		return this.createdByStaffUserId;
	}

	public String getTokenKeyId() {
		return this.tokenKeyId;
	}

	public byte[] getTokenHash() {
		return this.tokenHash.clone();
	}

	public Instant getExpiresAt() {
		return this.expiresAt;
	}

	/** Written by {@link PaymentLinkRepository#recordOpened} only, so opening never bumps the version. */
	public @Nullable Instant getLastOpenedAt() {
		return this.lastOpenedAt;
	}

	public @Nullable Instant getRevokedAt() {
		return this.revokedAt;
	}

	public @Nullable PaymentLinkRevocationReason getRevocationReason() {
		return this.revocationReason;
	}

	/** Without the token's hash. */
	@Override
	public String toString() {
		return "PaymentLinkEntity[id=" + getId() + ", status=" + this.status + "]";
	}

}
