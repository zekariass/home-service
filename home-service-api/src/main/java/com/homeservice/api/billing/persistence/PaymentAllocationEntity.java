package com.homeservice.api.billing.persistence;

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

import org.hibernate.annotations.Immutable;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/** The part of one payment that settles one invoice (Design §10.11). Append-only. */
@Entity
@Immutable
@Table(name = "payment_allocations")
public class PaymentAllocationEntity extends MarketScopedEntity {

	@Column(name = "payment_id", nullable = false, updatable = false)
	private UUID paymentId;

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "amount_currency", nullable = false, length = 3, updatable = false))
	private Money amount;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "payment_amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "payment_currency", nullable = false, length = 3, updatable = false))
	private Money paymentAmount;

	@Column(name = "allocated_at", nullable = false, updatable = false)
	private Instant allocatedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "allocated_by_type", nullable = false, length = 20, updatable = false)
	private ActorType allocatedByType;

	@Column(name = "allocated_by_id", nullable = false, length = 200, updatable = false)
	private String allocatedById;

	@Column(name = "source", nullable = false, length = 100, updatable = false)
	private String source;

	/** For JPA. */
	protected PaymentAllocationEntity() {
		this.paymentId = new UUID(0, 0);
		this.invoiceId = new UUID(0, 0);
		this.amount = Money.zero("XXX");
		this.paymentAmount = this.amount;
		this.allocatedAt = Instant.EPOCH;
		this.allocatedByType = ActorType.SYSTEM;
		this.allocatedById = "";
		this.source = "";
	}

	/** @param amount positive, at most the payment, both aligned to {@code currency} */
	public PaymentAllocationEntity(UUID paymentId, UUID invoiceId, Money amount, Money paymentAmount,
			CurrencyDefinition currency, Instant allocatedAt, Actor allocatedBy, String source) {
		this.paymentId = Objects.requireNonNull(paymentId, "paymentId");
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		this.amount = Objects.requireNonNull(amount, "amount").requireAligned(currency);
		this.paymentAmount = Objects.requireNonNull(paymentAmount, "paymentAmount").requireAligned(currency);
		if (!amount.isPositive() || amount.isGreaterThan(paymentAmount)) {
			throw new IllegalArgumentException("An allocation is positive and at most its payment");
		}
		this.allocatedAt = Objects.requireNonNull(allocatedAt, "allocatedAt");
		this.allocatedByType = allocatedBy.type();
		this.allocatedById = allocatedBy.id();
		this.source = Objects.requireNonNull(source, "source");
	}

	public UUID getPaymentId() {
		return this.paymentId;
	}

	public UUID getInvoiceId() {
		return this.invoiceId;
	}

	public Money getAmount() {
		return this.amount;
	}

	public Money getPaymentAmount() {
		return this.paymentAmount;
	}

	public Instant getAllocatedAt() {
		return this.allocatedAt;
	}

	public Actor getAllocatedBy() {
		return new Actor(this.allocatedByType, this.allocatedById);
	}

	public String getSource() {
		return this.source;
	}

}
