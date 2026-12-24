package com.homeservice.api.billing.payment.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.PaymentIntentStatus;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A payment intent (Design §10.1): what one payer pays for one or more invoices, with a fixed
 * amount and currency. Its invoices are {@link PaymentIntentInvoiceEntity} rows. The status changes
 * only through the intent's transition table.
 */
@Entity
@Table(name = "payment_intents")
@DynamicUpdate
public class PaymentIntentEntity extends MarketScopedEntity {

	@Column(name = "payer_customer_id", nullable = false, updatable = false)
	private UUID payerCustomerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private PaymentIntentStatus status;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "amount_currency", nullable = false, length = 3, updatable = false))
	private Money amount;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "paid_attempt_id")
	private @Nullable UUID paidAttemptId;

	@Column(name = "paid_at")
	private @Nullable Instant paidAt;

	@Column(name = "allocation_refusal", length = 40)
	private @Nullable String allocationRefusal;

	/** For JPA. */
	protected PaymentIntentEntity() {
		this.payerCustomerId = new UUID(0, 0);
		this.status = PaymentIntentStatus.OPEN;
		this.amount = Money.zero("XXX");
		this.expiresAt = Instant.EPOCH;
	}

	/** @param amount positive, aligned to {@code currency}, which must be its currency */
	public PaymentIntentEntity(UUID payerCustomerId, Money amount, CurrencyDefinition currency, Instant expiresAt) {
		this.payerCustomerId = Objects.requireNonNull(payerCustomerId, "payerCustomerId");
		this.amount = Objects.requireNonNull(amount, "amount").requireAligned(currency);
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("A payment intent's amount must be positive");
		}
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
		this.status = PaymentIntentStatus.OPEN;
	}

	/** Stores the result of a transition of the intent table. */
	public void moveTo(PaymentIntentStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** Records the attempt that paid it. The status changes separately, through the table. */
	public void recordPaidBy(UUID attemptId, Instant paidAt) {
		if (this.paidAttemptId != null) {
			throw new IllegalStateException("Payment intent " + getId() + " is already paid");
		}
		this.paidAttemptId = Objects.requireNonNull(attemptId, "attemptId");
		this.paidAt = Objects.requireNonNull(paidAt, "paidAt");
	}

	/** Records why billing refused the allocation. The status changes separately, through the table. */
	public void recordAllocationRefusal(String reason) {
		this.allocationRefusal = Objects.requireNonNull(reason, "reason");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getPayerCustomerId() {
		return this.payerCustomerId;
	}

	public PaymentIntentStatus getStatus() {
		return this.status;
	}

	public Money getAmount() {
		return this.amount;
	}

	public Instant getExpiresAt() {
		return this.expiresAt;
	}

	public @Nullable UUID getPaidAttemptId() {
		return this.paidAttemptId;
	}

	public @Nullable Instant getPaidAt() {
		return this.paidAt;
	}

	public @Nullable String getAllocationRefusal() {
		return this.allocationRefusal;
	}

}
