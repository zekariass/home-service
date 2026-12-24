package com.homeservice.api.billing.persistence;

import java.time.Instant;
import java.time.LocalDate;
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
import org.hibernate.annotations.JdbcType;
import org.hibernate.type.descriptor.jdbc.LocalDateJdbcType;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.InvoiceKind;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * An invoice (Design §10.11). A draft holds its lines (written with it) and no number; issuing it
 * gives it its number and due dates, and from then on only its status and the running totals of
 * payments and credit notes change. The document columns are {@code updatable = false} or written
 * only by {@link #issue}, and the database rejects any other change to an issued invoice.
 */
@Entity
@Table(name = "invoices")
@DynamicUpdate
public class InvoiceEntity extends MarketScopedEntity {

	@Column(name = "agreement_id", nullable = false, updatable = false)
	private UUID agreementId;

	@Column(name = "billing_schedule_id", updatable = false)
	private @Nullable UUID billingScheduleId;

	@Column(name = "period_number", updatable = false)
	private @Nullable Integer periodNumber;

	@JdbcType(LocalDateJdbcType.class)
	@Column(name = "period_starts_on", updatable = false)
	private @Nullable LocalDate periodStartsOn;

	@JdbcType(LocalDateJdbcType.class)
	@Column(name = "period_ends_on", updatable = false)
	private @Nullable LocalDate periodEndsOn;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, length = 20, updatable = false)
	private InvoiceKind kind;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private InvoiceStatus status;

	@Column(name = "payer_customer_id", nullable = false, updatable = false)
	private UUID payerCustomerId;

	@Column(name = "number", length = 32)
	private @Nullable String number;

	@Column(name = "number_sequence")
	private @Nullable Long numberSequence;

	@Column(name = "issued_at")
	private @Nullable Instant issuedAt;

	@Column(name = "due_at")
	private @Nullable Instant dueAt;

	@Column(name = "overdue_at")
	private @Nullable Instant overdueAt;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "total_amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "total_currency", nullable = false, length = 3, updatable = false))
	private Money total;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "paid_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "paid_currency", nullable = false, length = 3))
	private Money paid;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "credited_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "credited_currency", nullable = false, length = 3))
	private Money credited;

	/** For JPA. */
	protected InvoiceEntity() {
		this.agreementId = new UUID(0, 0);
		this.kind = InvoiceKind.ADDITIONAL;
		this.status = InvoiceStatus.DRAFT;
		this.payerCustomerId = new UUID(0, 0);
		this.total = Money.zero("XXX");
		this.paid = this.total;
		this.credited = this.total;
	}

	/**
	 * A new draft.
	 * @param period the schedule period it invoices, for a {@link InvoiceKind#PERIOD} invoice; null
	 * for an additional one
	 * @param total the sum of its lines, aligned to {@code currency}, which must be its currency
	 */
	public InvoiceEntity(UUID agreementId, UUID payerCustomerId, @Nullable SchedulePeriod period, Money total,
			CurrencyDefinition currency) {
		this.agreementId = Objects.requireNonNull(agreementId, "agreementId");
		this.payerCustomerId = Objects.requireNonNull(payerCustomerId, "payerCustomerId");
		if (period != null) {
			this.kind = InvoiceKind.PERIOD;
			this.billingScheduleId = period.billingScheduleId();
			this.periodNumber = period.number();
			this.periodStartsOn = period.startsOn();
			this.periodEndsOn = period.endsOn();
		}
		else {
			this.kind = InvoiceKind.ADDITIONAL;
		}
		this.status = InvoiceStatus.DRAFT;
		this.total = Objects.requireNonNull(total, "total").requireAligned(currency);
		if (total.isNegative()) {
			throw new IllegalArgumentException("An invoice's total cannot be negative");
		}
		this.paid = Money.zero(total.currency());
		this.credited = Money.zero(total.currency());
	}

	/** Gives a draft its number and dates. The status changes separately, through the table. */
	public void issue(NumberSeriesEntity.TakenNumber taken, Instant issuedAt, Instant dueAt, Instant overdueAt) {
		if (this.number != null) {
			throw new IllegalStateException("Invoice " + this.number + " is already issued");
		}
		if (dueAt.isBefore(issuedAt) || overdueAt.isBefore(dueAt)) {
			throw new IllegalArgumentException("An invoice is due after it is issued, and overdue after it is due");
		}
		this.number = taken.number();
		this.numberSequence = taken.sequence();
		this.issuedAt = issuedAt;
		this.dueAt = dueAt;
		this.overdueAt = overdueAt;
	}

	/** Stores the result of a transition of the invoice table. */
	public void moveTo(InvoiceStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** Adds an allocated payment; aligned to {@code currency}, which must be the invoice's. */
	public void recordPayment(Money amount, CurrencyDefinition currency) {
		this.paid = this.paid.plus(positive(amount).requireAligned(currency));
	}

	/** Adds a credit note's amount; aligned to {@code currency}, which must be the invoice's. */
	public void recordCredit(Money amount, CurrencyDefinition currency) {
		Money credited = this.credited.plus(positive(amount).requireAligned(currency));
		if (credited.isGreaterThan(this.total)) {
			throw new IllegalArgumentException("Credit notes cannot exceed the invoice's total");
		}
		this.credited = credited;
	}

	private static Money positive(Money amount) {
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("The amount must be positive");
		}
		return amount;
	}

	/** What is still owed: the total less credit notes and payments. Negative if more was paid. */
	public Money balance() {
		return this.total.minus(this.credited).minus(this.paid);
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getAgreementId() {
		return this.agreementId;
	}

	public @Nullable UUID getBillingScheduleId() {
		return this.billingScheduleId;
	}

	public @Nullable Integer getPeriodNumber() {
		return this.periodNumber;
	}

	public @Nullable LocalDate getPeriodStartsOn() {
		return this.periodStartsOn;
	}

	public @Nullable LocalDate getPeriodEndsOn() {
		return this.periodEndsOn;
	}

	public InvoiceKind getKind() {
		return this.kind;
	}

	public InvoiceStatus getStatus() {
		return this.status;
	}

	public UUID getPayerCustomerId() {
		return this.payerCustomerId;
	}

	public @Nullable String getNumber() {
		return this.number;
	}

	public @Nullable Long getNumberSequence() {
		return this.numberSequence;
	}

	public @Nullable Instant getIssuedAt() {
		return this.issuedAt;
	}

	public @Nullable Instant getDueAt() {
		return this.dueAt;
	}

	public @Nullable Instant getOverdueAt() {
		return this.overdueAt;
	}

	public Money getTotal() {
		return this.total;
	}

	public Money getPaid() {
		return this.paid;
	}

	public Money getCredited() {
		return this.credited;
	}

	/**
	 * The billing-schedule period an invoice is for.
	 * @param endsOn the first local date after the period
	 */
	public record SchedulePeriod(UUID billingScheduleId, int number, LocalDate startsOn, LocalDate endsOn) {

		public SchedulePeriod {
			Objects.requireNonNull(billingScheduleId, "billingScheduleId");
			if (number < 0) {
				throw new IllegalArgumentException("A period number is at least 0");
			}
			if (!endsOn.isAfter(startsOn)) {
				throw new IllegalArgumentException("A period ends after it starts");
			}
		}

	}

}
