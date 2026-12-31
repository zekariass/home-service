package com.homeservice.api.promotions.persistence;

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

import org.jspecify.annotations.Nullable;

import com.homeservice.api.promotions.DiscountCap;
import com.homeservice.api.promotions.DiscountReleaseReason;
import com.homeservice.api.promotions.InvoiceDiscountKind;
import com.homeservice.api.promotions.InvoiceDiscountStatus;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One discount on one invoice (promotions.yaml InvoiceDiscount): HELD at checkout, then APPLIED as
 * billing's credit note or RELEASED. Its amount is fixed when it is held. Change the status only
 * through the discount's transition table.
 */
@Entity
@Table(name = "invoice_discounts")
public class InvoiceDiscountEntity extends MarketScopedEntity {

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Column(name = "payer_customer_id", nullable = false, updatable = false)
	private UUID payerCustomerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, updatable = false)
	private InvoiceDiscountKind kind;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private InvoiceDiscountStatus status;

	@Column(name = "promotion_id", updatable = false)
	private @Nullable UUID promotionId;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "amount_currency", nullable = false, length = 3, updatable = false))
	private Money amount;

	@Enumerated(EnumType.STRING)
	@Column(name = "capped_by", updatable = false)
	private @Nullable DiscountCap cappedBy;

	@Column(name = "held_until", nullable = false, updatable = false)
	private Instant heldUntil;

	@Column(name = "credit_note_id")
	private @Nullable UUID creditNoteId;

	@Column(name = "credit_note_number", length = 32)
	private @Nullable String creditNoteNumber;

	@Column(name = "applied_at")
	private @Nullable Instant appliedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "release_reason")
	private @Nullable DiscountReleaseReason releaseReason;

	@Column(name = "released_at")
	private @Nullable Instant releasedAt;

	protected InvoiceDiscountEntity() {
		this.invoiceId = new UUID(0, 0);
		this.payerCustomerId = new UUID(0, 0);
		this.kind = InvoiceDiscountKind.PROMOTION_CODE;
		this.status = InvoiceDiscountStatus.HELD;
		this.amount = Money.zero("XXX");
		this.heldUntil = Instant.EPOCH;
	}

	/**
	 * A HELD promotion-code discount.
	 * @param amount positive, already rounded, aligned to {@code currency}
	 */
	public InvoiceDiscountEntity(UUID invoiceId, UUID payerCustomerId, UUID promotionId, Money amount,
			CurrencyDefinition currency, @Nullable DiscountCap cappedBy, Instant heldUntil) {
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		this.payerCustomerId = Objects.requireNonNull(payerCustomerId, "payerCustomerId");
		this.kind = InvoiceDiscountKind.PROMOTION_CODE;
		this.status = InvoiceDiscountStatus.HELD;
		this.promotionId = Objects.requireNonNull(promotionId, "promotionId");
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("A discount takes a positive amount");
		}
		this.amount = amount.requireAligned(currency);
		this.cappedBy = cappedBy;
		this.heldUntil = Objects.requireNonNull(heldUntil, "heldUntil");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/** HELD -commit-> APPLIED (the table's {@code to}): the credit note billing issued for it. */
	public void recordApplied(InvoiceDiscountStatus to, UUID creditNoteId, String creditNoteNumber, Instant at) {
		this.status = Objects.requireNonNull(to, "to");
		this.creditNoteId = Objects.requireNonNull(creditNoteId, "creditNoteId");
		this.creditNoteNumber = Objects.requireNonNull(creditNoteNumber, "creditNoteNumber");
		this.appliedAt = Objects.requireNonNull(at, "at");
	}

	/** HELD -> RELEASED (the table's {@code to}), with the reason. */
	public void recordReleased(InvoiceDiscountStatus to, DiscountReleaseReason reason, Instant at) {
		this.status = Objects.requireNonNull(to, "to");
		this.releaseReason = Objects.requireNonNull(reason, "reason");
		this.releasedAt = Objects.requireNonNull(at, "at");
	}

	public UUID getInvoiceId() {
		return this.invoiceId;
	}

	public UUID getPayerCustomerId() {
		return this.payerCustomerId;
	}

	public InvoiceDiscountKind getKind() {
		return this.kind;
	}

	public InvoiceDiscountStatus getStatus() {
		return this.status;
	}

	public @Nullable UUID getPromotionId() {
		return this.promotionId;
	}

	public Money getAmount() {
		return this.amount;
	}

	public @Nullable DiscountCap getCappedBy() {
		return this.cappedBy;
	}

	public Instant getHeldUntil() {
		return this.heldUntil;
	}

	public @Nullable UUID getCreditNoteId() {
		return this.creditNoteId;
	}

	public @Nullable String getCreditNoteNumber() {
		return this.creditNoteNumber;
	}

	public @Nullable Instant getAppliedAt() {
		return this.appliedAt;
	}

	public @Nullable DiscountReleaseReason getReleaseReason() {
		return this.releaseReason;
	}

	public @Nullable Instant getReleasedAt() {
		return this.releasedAt;
	}

	/** Without the amount: a discount is part of a customer's order and stays out of logs. */
	@Override
	public String toString() {
		return "InvoiceDiscountEntity[id=" + getId() + ", kind=" + this.kind + ", status=" + this.status + "]";
	}

}
