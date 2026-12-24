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

import com.homeservice.api.billing.PaymentAttemptStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One try at paying an intent through one gateway (Design §10.1 step 3). Its ID is the merchant
 * reference and the gateway idempotency key. The status changes only through the attempt's
 * transition table; the database lets at most one attempt of an intent be {@code SUCCEEDED}.
 */
@Entity
@Table(name = "payment_attempts")
@DynamicUpdate
public class PaymentAttemptEntity extends MarketScopedEntity {

	@Column(name = "intent_id", nullable = false, updatable = false)
	private UUID intentId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private PaymentAttemptStatus status;

	@Column(name = "method", nullable = false, length = 40, updatable = false)
	private String method;

	@Column(name = "gateway", nullable = false, length = 40, updatable = false)
	private String gateway;

	@Column(name = "idempotency_key", nullable = false, length = 100, updatable = false)
	private String idempotencyKey;

	@Column(name = "gateway_transaction_id", length = 100)
	private @Nullable String gatewayTransactionId;

	@Column(name = "checkout_url", length = 2000)
	private @Nullable String checkoutUrl;

	@Column(name = "failure_code", length = 60)
	private @Nullable String failureCode;

	@Column(name = "confirmed_at")
	private @Nullable Instant confirmedAt;

	/** For JPA. */
	protected PaymentAttemptEntity() {
		this.intentId = new UUID(0, 0);
		this.status = PaymentAttemptStatus.CREATED;
		this.method = "";
		this.gateway = "";
		this.idempotencyKey = "";
	}

	public PaymentAttemptEntity(UUID intentId, String method, String gateway, String idempotencyKey) {
		this.intentId = Objects.requireNonNull(intentId, "intentId");
		this.method = Objects.requireNonNull(method, "method");
		this.gateway = Objects.requireNonNull(gateway, "gateway");
		this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
		this.status = PaymentAttemptStatus.CREATED;
	}

	/** Stores the result of a transition of the attempt table. */
	public void moveTo(PaymentAttemptStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** What the gateway said when it started the payment. */
	public void recordCheckout(@Nullable String gatewayTransactionId, @Nullable String checkoutUrl) {
		recordGatewayTransaction(gatewayTransactionId);
		this.checkoutUrl = checkoutUrl;
	}

	/** The gateway's ID for the payment, when it first tells it. */
	public void recordGatewayTransaction(@Nullable String gatewayTransactionId) {
		if (gatewayTransactionId != null && this.gatewayTransactionId == null) {
			this.gatewayTransactionId = truncate(gatewayTransactionId, 100);
		}
	}

	/** The gateway's reason code for a refusal or failure. */
	public void recordFailure(@Nullable String failureCode) {
		this.failureCode = (failureCode != null) ? truncate(failureCode, 60) : null;
	}

	/** When the gateway's confirmed success was recorded. */
	public void recordConfirmation(Instant confirmedAt) {
		this.confirmedAt = Objects.requireNonNull(confirmedAt, "confirmedAt");
	}

	private static String truncate(String value, int length) {
		return (value.length() <= length) ? value : value.substring(0, length);
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getIntentId() {
		return this.intentId;
	}

	public PaymentAttemptStatus getStatus() {
		return this.status;
	}

	public String getMethod() {
		return this.method;
	}

	public String getGateway() {
		return this.gateway;
	}

	public String getIdempotencyKey() {
		return this.idempotencyKey;
	}

	public @Nullable String getGatewayTransactionId() {
		return this.gatewayTransactionId;
	}

	public @Nullable String getCheckoutUrl() {
		return this.checkoutUrl;
	}

	public @Nullable String getFailureCode() {
		return this.failureCode;
	}

	public @Nullable Instant getConfirmedAt() {
		return this.confirmedAt;
	}

}
