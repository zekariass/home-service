package com.homeservice.api.billing.persistence;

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
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One line of an invoice, written with its draft and never changed ({@link Immutable}; the
 * database also refuses lines for an issued invoice).
 */
@Entity
@Immutable
@Table(name = "invoice_lines")
public class InvoiceLineEntity extends MarketScopedEntity {

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Column(name = "line_number", nullable = false, updatable = false)
	private int lineNumber;

	@Enumerated(EnumType.STRING)
	@Column(name = "item", nullable = false, length = 30, updatable = false)
	private InvoiceItem item;

	@Column(name = "quantity", nullable = false, updatable = false)
	private int quantity;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "unit_amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "unit_currency", nullable = false, length = 3, updatable = false))
	private Money unitAmount;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "amount_currency", nullable = false, length = 3, updatable = false))
	private Money amount;

	@Column(name = "occurrence_id", updatable = false)
	private @Nullable UUID occurrenceId;

	@Column(name = "price_snapshot_id", updatable = false)
	private @Nullable UUID priceSnapshotId;

	/** For JPA. */
	protected InvoiceLineEntity() {
		this.invoiceId = new UUID(0, 0);
		this.item = InvoiceItem.VISIT;
		this.unitAmount = Money.zero("XXX");
		this.amount = this.unitAmount;
	}

	/**
	 * A line of a draft: {@code quantity} times {@code unitAmount}.
	 * @param unitAmount aligned to {@code currency}, which must be its currency
	 */
	public InvoiceLineEntity(UUID invoiceId, int lineNumber, InvoiceItem item, int quantity, Money unitAmount,
			CurrencyDefinition currency, @Nullable UUID occurrenceId, @Nullable UUID priceSnapshotId) {
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		if (lineNumber < 1 || quantity < 1) {
			throw new IllegalArgumentException("Line numbers and quantities start at 1");
		}
		this.lineNumber = lineNumber;
		this.item = Objects.requireNonNull(item, "item");
		this.quantity = quantity;
		this.unitAmount = Objects.requireNonNull(unitAmount, "unitAmount").requireAligned(currency);
		if (unitAmount.isNegative()) {
			throw new IllegalArgumentException("A line's unit amount cannot be negative");
		}
		this.amount = unitAmount.multipliedBy(quantity).requireAligned(currency);
		this.occurrenceId = occurrenceId;
		this.priceSnapshotId = priceSnapshotId;
	}

	public UUID getInvoiceId() {
		return this.invoiceId;
	}

	public int getLineNumber() {
		return this.lineNumber;
	}

	public InvoiceItem getItem() {
		return this.item;
	}

	public int getQuantity() {
		return this.quantity;
	}

	public Money getUnitAmount() {
		return this.unitAmount;
	}

	public Money getAmount() {
		return this.amount;
	}

	public @Nullable UUID getOccurrenceId() {
		return this.occurrenceId;
	}

	public @Nullable UUID getPriceSnapshotId() {
		return this.priceSnapshotId;
	}

}
