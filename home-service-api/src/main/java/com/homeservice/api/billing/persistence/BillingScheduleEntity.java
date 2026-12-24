package com.homeservice.api.billing.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcType;
import org.hibernate.type.descriptor.jdbc.LocalDateJdbcType;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.BillingCadence;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * An agreement's billing schedule (Design §4.3): it divides the agreement into periods, and each
 * period gets one invoice. The terms are copied from the agreement when billing starts.
 */
@Entity
@Table(name = "billing_schedules")
public class BillingScheduleEntity extends MarketScopedEntity {

	@Column(name = "agreement_id", nullable = false, updatable = false)
	private UUID agreementId;

	@Enumerated(EnumType.STRING)
	@Column(name = "agreement_kind", nullable = false, length = 20, updatable = false)
	private AgreementKind agreementKind;

	@Column(name = "payer_customer_id", nullable = false, updatable = false)
	private UUID payerCustomerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "cadence", nullable = false, length = 10, updatable = false)
	private BillingCadence cadence;

	@Column(name = "cycle_days", updatable = false)
	private @Nullable Integer cycleDays;

	@JdbcType(LocalDateJdbcType.class)
	@Column(name = "anchor_date", nullable = false, updatable = false)
	private LocalDate anchorDate;

	@Column(name = "time_zone", nullable = false, updatable = false)
	private ZoneId timeZone;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "unit_price_amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "unit_price_currency", nullable = false, length = 3, updatable = false))
	private Money unitPrice;

	@Column(name = "next_period", nullable = false)
	private int nextPeriod;

	@Column(name = "next_issue_at")
	private @Nullable Instant nextIssueAt;

	@Column(name = "ended_at")
	private @Nullable Instant endedAt;

	/** For JPA. */
	protected BillingScheduleEntity() {
		this.agreementId = new UUID(0, 0);
		this.agreementKind = AgreementKind.ONE_TIME_ORDER;
		this.payerCustomerId = new UUID(0, 0);
		this.cadence = BillingCadence.SINGLE;
		this.anchorDate = LocalDate.EPOCH;
		this.timeZone = ZoneId.of("UTC");
		this.unitPrice = Money.zero("XXX");
	}

	/**
	 * A new schedule, about to invoice period 0.
	 * @param cycleDays the cycle length in days, for {@link BillingCadence#CYCLE} only
	 * @param unitPrice aligned to {@code currency}, which must be its currency
	 */
	public BillingScheduleEntity(UUID agreementId, AgreementKind agreementKind, UUID payerCustomerId,
			BillingCadence cadence, @Nullable Integer cycleDays, LocalDate anchorDate, ZoneId timeZone, Money unitPrice,
			CurrencyDefinition currency) {
		this.agreementId = Objects.requireNonNull(agreementId, "agreementId");
		this.agreementKind = Objects.requireNonNull(agreementKind, "agreementKind");
		this.payerCustomerId = Objects.requireNonNull(payerCustomerId, "payerCustomerId");
		this.cadence = Objects.requireNonNull(cadence, "cadence");
		if ((cadence == BillingCadence.CYCLE) != (cycleDays != null)) {
			throw new IllegalArgumentException("Only a cycle cadence has a cycle length");
		}
		this.cycleDays = cycleDays;
		this.anchorDate = Objects.requireNonNull(anchorDate, "anchorDate");
		this.timeZone = Objects.requireNonNull(timeZone, "timeZone");
		this.unitPrice = Objects.requireNonNull(unitPrice, "unitPrice").requireAligned(currency);
		this.nextPeriod = 0;
	}

	/** The next period to invoice is {@code period}, from {@code issueAt}. */
	public void waitForPeriod(int period, Instant issueAt) {
		if (period < this.nextPeriod) {
			throw new IllegalArgumentException("A billing schedule never goes back to period " + period);
		}
		this.nextPeriod = period;
		this.nextIssueAt = Objects.requireNonNull(issueAt, "issueAt");
	}

	/** The schedule invoices nothing more. */
	public void end(int nextPeriod, Instant at) {
		this.nextPeriod = Math.max(this.nextPeriod, nextPeriod);
		this.nextIssueAt = null;
		if (this.endedAt == null) {
			this.endedAt = Objects.requireNonNull(at, "at");
		}
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getAgreementId() {
		return this.agreementId;
	}

	public AgreementKind getAgreementKind() {
		return this.agreementKind;
	}

	public UUID getPayerCustomerId() {
		return this.payerCustomerId;
	}

	public BillingCadence getCadence() {
		return this.cadence;
	}

	public @Nullable Integer getCycleDays() {
		return this.cycleDays;
	}

	public LocalDate getAnchorDate() {
		return this.anchorDate;
	}

	public ZoneId getTimeZone() {
		return this.timeZone;
	}

	public Money getUnitPrice() {
		return this.unitPrice;
	}

	public int getNextPeriod() {
		return this.nextPeriod;
	}

	public @Nullable Instant getNextIssueAt() {
		return this.nextIssueAt;
	}

	public @Nullable Instant getEndedAt() {
		return this.endedAt;
	}

}
