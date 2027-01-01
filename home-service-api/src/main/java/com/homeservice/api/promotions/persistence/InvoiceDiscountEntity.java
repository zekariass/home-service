package com.homeservice.api.promotions.persistence;

import java.math.BigDecimal;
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
 * One discount on one invoice (promotions.yaml InvoiceDiscount), a promotion code or service credit:
 * HELD at checkout, then APPLIED as billing's credit note or RELEASED. Its amount is fixed when it is held. Change the status only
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

	/**
	 * What the customer asked to use at most, for a SERVICE_CREDIT discount: an amount in the
	 * discount's currency ({@code amount_currency}), so it is mapped as a plain amount.
	 */
	@Column(name = "requested_maximum_amount", precision = 19, scale = 4, updatable = false)
	private @Nullable BigDecimal requestedMaximumAmount;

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

	/**
	 * A HELD service credit discount: the amount it reserves of the payer's grants.
	 * @param amount positive, aligned to {@code currency}
	 * @param requestedMaximum what the payer asked to use at most, if they asked
	 */
	public static InvoiceDiscountEntity credit(UUID invoiceId, UUID payerCustomerId, Money amount,
			CurrencyDefinition currency, @Nullable DiscountCap cappedBy, Instant heldUntil,
			@Nullable Money requestedMaximum) {
		InvoiceDiscountEntity discount = new InvoiceDiscountEntity();
		discount.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		discount.payerCustomerId = Objects.requireNonNull(payerCustomerId, "payerCustomerId");
		discount.kind = InvoiceDiscountKind.SERVICE_CREDIT;
		discount.status = InvoiceDiscountStatus.HELD;
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("A discount takes a positive amount");
		}
		discount.amount = amount.requireAligned(currency);
		if (requestedMaximum != null && (!requestedMaximum.isPositive()
				|| !requestedMaximum.currency().equals(amount.currency()))) {
			throw new IllegalArgumentException("A requested maximum is positive, in the discount's currency");
		}
		discount.requestedMaximumAmount = (requestedMaximum == null) ? null
				: requestedMaximum.requireAligned(currency).amount();
		discount.cappedBy = cappedBy;
		discount.heldUntil = Objects.requireNonNull(heldUntil, "heldUntil");
		return discount;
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

	/** APPLIED -restore-> RESTORED (the table's {@code to}): what it took was given back (Q12). */
	public void recordRestored(InvoiceDiscountStatus to) {
		this.status = Objects.requireNonNull(to, "to");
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

	public @Nullable Money getRequestedMaximum() {
		BigDecimal maximum = this.requestedMaximumAmount;
		return (maximum == null) ? null : Money.of(maximum, this.amount.currency());
	}

	/** Without the amount: a discount is part of a customer's order and stays out of logs. */
	@Override
	public String toString() {
		return "InvoiceDiscountEntity[id=" + getId() + ", kind=" + this.kind + ", status=" + this.status + "]";
	}

}
