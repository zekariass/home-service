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

import com.homeservice.api.billing.CreditNoteReason;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/** A credit note against an issued invoice (Design §10.11). Append-only. */
@Entity
@Immutable
@Table(name = "credit_notes")
public class CreditNoteEntity extends MarketScopedEntity {

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Column(name = "number", nullable = false, length = 32, updatable = false)
	private String number;

	@Column(name = "number_sequence", nullable = false, updatable = false)
	private long numberSequence;

	@Enumerated(EnumType.STRING)
	@Column(name = "reason", nullable = false, length = 30, updatable = false)
	private CreditNoteReason reason;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "amount_currency", nullable = false, length = 3, updatable = false))
	private Money amount;

	@Column(name = "issued_at", nullable = false, updatable = false)
	private Instant issuedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "issued_by_type", nullable = false, length = 20, updatable = false)
	private ActorType issuedByType;

	@Column(name = "issued_by_id", nullable = false, length = 200, updatable = false)
	private String issuedById;

	@Column(name = "source", nullable = false, length = 100, updatable = false)
	private String source;

	/** For JPA. */
	protected CreditNoteEntity() {
		this.invoiceId = new UUID(0, 0);
		this.number = "";
		this.reason = CreditNoteReason.CORRECTION;
		this.amount = Money.zero("XXX");
		this.issuedAt = Instant.EPOCH;
		this.issuedByType = ActorType.SYSTEM;
		this.issuedById = "";
		this.source = "";
	}

	/** @param amount positive, aligned to {@code currency}, which must be its currency */
	public CreditNoteEntity(UUID invoiceId, NumberSeriesEntity.TakenNumber number, CreditNoteReason reason,
			Money amount, CurrencyDefinition currency, Instant issuedAt, Actor issuedBy, String source) {
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		this.number = number.number();
		this.numberSequence = number.sequence();
		this.reason = Objects.requireNonNull(reason, "reason");
		this.amount = Objects.requireNonNull(amount, "amount").requireAligned(currency);
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("A credit note's amount must be positive");
		}
		this.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt");
		this.issuedByType = issuedBy.type();
		this.issuedById = issuedBy.id();
		this.source = Objects.requireNonNull(source, "source");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getInvoiceId() {
		return this.invoiceId;
	}

	public String getNumber() {
		return this.number;
	}

	public long getNumberSequence() {
		return this.numberSequence;
	}

	public CreditNoteReason getReason() {
		return this.reason;
	}

	public Money getAmount() {
		return this.amount;
	}

	public Instant getIssuedAt() {
		return this.issuedAt;
	}

	public Actor getIssuedBy() {
		return new Actor(this.issuedByType, this.issuedById);
	}

	public String getSource() {
		return this.source;
	}

}
