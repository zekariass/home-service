package com.homeservice.api.billing.payment.persistence;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** One invoice a payment intent pays, and how much of it. Fixed when the intent is created. */
@Entity
@Immutable
@Table(name = "payment_intent_invoices")
public class PaymentIntentInvoiceEntity extends MarketScopedEntity {

	@Column(name = "intent_id", nullable = false, updatable = false)
	private UUID intentId;

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "amount_currency", nullable = false, length = 3, updatable = false))
	private Money amount;

	/** For JPA. */
	protected PaymentIntentInvoiceEntity() {
		this.intentId = new UUID(0, 0);
		this.invoiceId = new UUID(0, 0);
		this.amount = Money.zero("XXX");
	}

	/** @param amount positive, aligned to {@code currency} */
	public PaymentIntentInvoiceEntity(UUID intentId, UUID invoiceId, Money amount, CurrencyDefinition currency) {
		this.intentId = Objects.requireNonNull(intentId, "intentId");
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		this.amount = Objects.requireNonNull(amount, "amount").requireAligned(currency);
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("An intent's share of an invoice must be positive");
		}
	}

	public UUID getIntentId() {
		return this.intentId;
	}

	public UUID getInvoiceId() {
		return this.invoiceId;
	}

	public Money getAmount() {
		return this.amount;
	}

}
