package com.homeservice.api.billing.payment.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * An Idempotency-Key of a checkout request, in its caller's scope: which attempt (or payment link)
 * the first request with it made, and the HMAC fingerprint of that request, never its body
 * (contract {@code billing.yaml}, "RETRY, CHANGE OF METHOD AND NO DUPLICATE CHARGES").
 */
@Entity
@Table(name = "payment_idempotency_keys")
@DynamicUpdate
public class PaymentIdempotencyKeyEntity extends MarketScopedEntity {

	@Column(name = "caller", nullable = false, length = 60, updatable = false)
	private String caller;

	@Column(name = "operation", nullable = false, length = 40, updatable = false)
	private String operation;

	@Column(name = "idempotency_key", nullable = false, length = 64, updatable = false)
	private String idempotencyKey;

	@Column(name = "fingerprint_key_id", nullable = false, length = 40, updatable = false)
	private String fingerprintKeyId;

	@Column(name = "fingerprint", nullable = false, updatable = false)
	private byte[] fingerprint;

	@Column(name = "attempt_id", updatable = false)
	private @Nullable UUID attemptId;

	@Column(name = "payment_link_id", updatable = false)
	private @Nullable UUID paymentLinkId;

	@Column(name = "handling_until")
	private @Nullable Instant handlingUntil;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	/** For JPA. */
	protected PaymentIdempotencyKeyEntity() {
		this.caller = "";
		this.operation = "";
		this.idempotencyKey = "";
		this.fingerprintKeyId = "";
		this.fingerprint = new byte[0];
		this.expiresAt = Instant.EPOCH;
	}

	/**
	 * @param caller {@code customer:<id>}, {@code payment-link:<id>} or {@code staff:<id>}
	 * @param attemptId the attempt the request started, or null for a link it created
	 * @param paymentLinkId the link the request created, or null for an attempt
	 * @param handlingUntil until when the request counts as still being handled, or null if done
	 */
	public PaymentIdempotencyKeyEntity(String caller, String operation, String idempotencyKey, String fingerprintKeyId,
			byte[] fingerprint, @Nullable UUID attemptId, @Nullable UUID paymentLinkId, @Nullable Instant handlingUntil,
			Instant expiresAt) {
		this.caller = Objects.requireNonNull(caller, "caller");
		this.operation = Objects.requireNonNull(operation, "operation");
		this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
		this.fingerprintKeyId = Objects.requireNonNull(fingerprintKeyId, "fingerprintKeyId");
		this.fingerprint = fingerprint.clone();
		if ((attemptId == null) == (paymentLinkId == null)) {
			throw new IllegalArgumentException("An idempotency key resolves to an attempt or a link");
		}
		this.attemptId = attemptId;
		this.paymentLinkId = paymentLinkId;
		this.handlingUntil = handlingUntil;
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
	}

	/** The request is being handled again, until {@code until} (a retry asking the gateway again). */
	public void handleUntil(Instant until) {
		this.handlingUntil = Objects.requireNonNull(until, "until");
	}

	/** The request's answer is final. */
	public void handled() {
		this.handlingUntil = null;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public String getFingerprintKeyId() {
		return this.fingerprintKeyId;
	}

	public byte[] getFingerprint() {
		return this.fingerprint.clone();
	}

	public @Nullable UUID getAttemptId() {
		return this.attemptId;
	}

	public @Nullable UUID getPaymentLinkId() {
		return this.paymentLinkId;
	}

	public @Nullable Instant getHandlingUntil() {
		return this.handlingUntil;
	}

	public Instant getExpiresAt() {
		return this.expiresAt;
	}

	@Override
	public String toString() {
		return "PaymentIdempotencyKeyEntity[id=" + getId() + ", operation=" + this.operation + "]";
	}

}
