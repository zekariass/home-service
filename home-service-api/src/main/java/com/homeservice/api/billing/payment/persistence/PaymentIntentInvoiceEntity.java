package com.homeservice.api.billing.payment.persistence;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One invoice a payment intent pays, and how much of it, fixed when the intent is created. While the
 * intent is open the share also holds the invoice as its open invoice: the database lets an invoice
 * have one open intent at a time ({@code payment_intent_invoices_one_open_intent}).
 */
@Entity
@DynamicUpdate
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

	@Column(name = "open_invoice_id")
	private @Nullable UUID openInvoiceId;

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
		this.openInvoiceId = invoiceId;
	}

	/** The intent is no longer open (paid or expired): the invoice may have another open intent. */
	public void close() {
		this.openInvoiceId = null;
	}

	/** Whether this share still holds its invoice for an open intent. */
	public boolean isOpen() {
		return this.openInvoiceId != null;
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
