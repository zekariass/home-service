package com.homeservice.api.scheduling.persistence;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcType;
import org.hibernate.type.descriptor.jdbc.LocalDateJdbcType;
import org.hibernate.type.descriptor.jdbc.LocalTimeJdbcType;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One version of an agreement's schedule (see the {@code schedules} table). Number 1 comes with
 * the agreement and takes effect at once; later numbers are proposed by scope changes and take
 * effect when one is applied.
 */
@Entity
@Table(name = "schedules")
public class ScheduleEntity extends MarketScopedEntity {

	/** The shape of a stored rule. */
	enum RuleType {

		ONE_TIME, WEEKLY

	}

	@Column(name = "agreement_id", nullable = false, updatable = false)
	private UUID agreementId;

	@Column(name = "number", nullable = false, updatable = false)
	private int number;

	@Enumerated(EnumType.STRING)
	@Column(name = "rule_type", nullable = false, length = 10, updatable = false)
	private RuleType ruleType;

	@JdbcType(LocalDateJdbcType.class)
	@Column(name = "starts_on", nullable = false, updatable = false)
	private LocalDate startsOn;

	@JdbcType(LocalDateJdbcType.class)
	@Column(name = "ends_on", updatable = false)
	private @Nullable LocalDate endsOn;

	@Convert(converter = WeekdaysConverter.class)
	@Column(name = "weekdays", length = 70, updatable = false)
	private @Nullable Set<DayOfWeek> weekdays;

	@JdbcType(LocalTimeJdbcType.class)
	@Column(name = "start_time", nullable = false, updatable = false)
	private LocalTime startTime;

	@Column(name = "duration_minutes", nullable = false, updatable = false)
	private int durationMinutes;

	@Column(name = "interval_weeks", updatable = false)
	private @Nullable Integer intervalWeeks;

	@Column(name = "effective_from")
	private @Nullable Instant effectiveFrom;

	@Column(name = "effective_until")
	private @Nullable Instant effectiveUntil;

	/** For JPA. */
	protected ScheduleEntity() {
		this.agreementId = new UUID(0, 0);
		this.ruleType = RuleType.ONE_TIME;
		this.startsOn = LocalDate.EPOCH;
		this.startTime = LocalTime.MIDNIGHT;
	}

	/** A schedule version, not yet in effect. */
	public ScheduleEntity(UUID agreementId, int number, ScheduleRule rule) {
		this.agreementId = Objects.requireNonNull(agreementId, "agreementId");
		this.number = number;
		this.startsOn = rule.startsOn();
		this.startTime = rule.startTime();
		this.durationMinutes = Math.toIntExact(rule.duration().toMinutes());
		switch (rule) {
			case ScheduleRule.OneTime oneTime -> this.ruleType = RuleType.ONE_TIME;
			case ScheduleRule.Weekly weekly -> {
				this.ruleType = RuleType.WEEKLY;
				this.endsOn = weekly.endsOn();
				this.weekdays = weekly.days();
				this.intervalWeeks = weekly.intervalWeeks();
			}
		}
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getAgreementId() {
		return this.agreementId;
	}

	public int getNumber() {
		return this.number;
	}

	public @Nullable Instant getEffectiveFrom() {
		return this.effectiveFrom;
	}

	public @Nullable Instant getEffectiveUntil() {
		return this.effectiveUntil;
	}

	/** Whether this version has taken effect. */
	public boolean isEffective() {
		return this.effectiveFrom != null;
	}

	/** The rule, as it was stored. */
	public ScheduleRule rule() {
		Duration duration = Duration.ofMinutes(this.durationMinutes);
		return switch (this.ruleType) {
			case ONE_TIME -> new ScheduleRule.OneTime(this.startsOn, this.startTime, duration);
			case WEEKLY -> new ScheduleRule.Weekly(this.startsOn, this.endsOn, Objects.requireNonNull(this.weekdays),
					this.startTime, duration, Objects.requireNonNull(this.intervalWeeks));
		};
	}

	/** Makes this version the one in effect from {@code from}. */
	public void takeEffect(Instant from) {
		if (this.effectiveFrom != null) {
			throw new IllegalStateException("Schedule " + getId() + " is already in effect");
		}
		this.effectiveFrom = Objects.requireNonNull(from, "from");
	}

	/** Ends this version at {@code until}, where the next one takes over. */
	public void endAt(Instant until) {
		if (this.effectiveFrom == null || this.effectiveUntil != null) {
			throw new IllegalStateException("Schedule " + getId() + " is not the version in effect");
		}
		this.effectiveUntil = until.isBefore(this.effectiveFrom) ? this.effectiveFrom : until;
	}

}
