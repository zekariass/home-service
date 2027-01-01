package com.homeservice.api.scheduling.persistence;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.JdbcType;
import org.hibernate.type.descriptor.jdbc.LocalDateTimeJdbcType;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.agreement.LockReason;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * An occurrence: a visit or a placement shift (see the {@code occurrences} table). Its status
 * changes only through the occurrence transition table.
 */
@Entity
@Table(name = "occurrences")
public class OccurrenceEntity extends MarketScopedEntity {

	@Column(name = "agreement_id", nullable = false, updatable = false)
	private UUID agreementId;

	@Column(name = "schedule_id", nullable = false)
	private UUID scheduleId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private OccurrenceStatus status;

	@JdbcType(LocalDateTimeJdbcType.class)
	@Column(name = "slot_local_start")
	private @Nullable LocalDateTime slot;

	@Column(name = "starts_at", nullable = false)
	private Instant startsAt;

	@Column(name = "ends_at", nullable = false)
	private Instant endsAt;

	@Column(name = "time_zone", nullable = false, updatable = false)
	private ZoneId timeZone;

	@Column(name = "on_public_holiday", nullable = false)
	private boolean onPublicHoliday;

	@Column(name = "extended_minutes", nullable = false)
	private int extendedMinutes;

	@Column(name = "replaces_occurrence_id", updatable = false)
	private @Nullable UUID replacesOccurrenceId;

	@Column(name = "held_unpaid", nullable = false)
	private boolean heldUnpaid;

	@Column(name = "held_unpaid_at")
	private @Nullable Instant heldUnpaidAt;

	@ElementCollection(fetch = FetchType.LAZY)
	@Fetch(FetchMode.SUBSELECT)
	@CollectionTable(name = "occurrence_locks", joinColumns = @JoinColumn(name = "occurrence_id"))
	@Enumerated(EnumType.STRING)
	@Column(name = "reason", nullable = false, length = 20)
	private Set<LockReason> locks = EnumSet.noneOf(LockReason.class);

	/** For JPA. */
	protected OccurrenceEntity() {
		this.agreementId = new UUID(0, 0);
		this.scheduleId = new UUID(0, 0);
		this.status = OccurrenceStatus.SCHEDULED;
		this.startsAt = Instant.EPOCH;
		this.endsAt = Instant.EPOCH;
		this.timeZone = ZoneId.of("UTC");
	}

	/**
	 * A scheduled occurrence.
	 * @param slot the schedule slot it fills, or {@code null} for one that replaces another
	 * @param replacesOccurrenceId the occurrence a reschedule replaces with this one, if any
	 */
	public OccurrenceEntity(UUID agreementId, UUID scheduleId, @Nullable LocalDateTime slot, Instant startsAt,
			Instant endsAt, ZoneId timeZone, boolean onPublicHoliday, @Nullable UUID replacesOccurrenceId) {
		this.agreementId = Objects.requireNonNull(agreementId, "agreementId");
		this.scheduleId = Objects.requireNonNull(scheduleId, "scheduleId");
		this.status = OccurrenceStatus.SCHEDULED;
		this.slot = slot;
		this.timeZone = Objects.requireNonNull(timeZone, "timeZone");
		this.onPublicHoliday = onPublicHoliday;
		this.replacesOccurrenceId = replacesOccurrenceId;
		setTimes(startsAt, endsAt);
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getAgreementId() {
		return this.agreementId;
	}

	public UUID getScheduleId() {
		return this.scheduleId;
	}

	public OccurrenceStatus getStatus() {
		return this.status;
	}

	public @Nullable LocalDateTime getSlot() {
		return this.slot;
	}

	public Instant getStartsAt() {
		return this.startsAt;
	}

	public Instant getEndsAt() {
		return this.endsAt;
	}

	public ZoneId getTimeZone() {
		return this.timeZone;
	}

	public boolean isOnPublicHoliday() {
		return this.onPublicHoliday;
	}

	public Duration getExtension() {
		return Duration.ofMinutes(this.extendedMinutes);
	}

	public @Nullable UUID getReplacesOccurrenceId() {
		return this.replacesOccurrenceId;
	}

	public Set<LockReason> getLocks() {
		return Collections.unmodifiableSet(this.locks);
	}

	/**
	 * Whether a plan change must leave it alone at {@code now}: it is not scheduled any more, it
	 * has a lock, or it starts within {@code lockWindow} (or has started).
	 */
	public boolean isLockedAt(Instant now, Duration lockWindow) {
		return this.status != OccurrenceStatus.SCHEDULED || !this.locks.isEmpty()
				|| !this.startsAt.isAfter(now.plus(lockWindow));
	}

	/** Stores the status a transition reached. Only the scheduling services call this. */
	public void moveTo(OccurrenceStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** New times from a changed plan (an unlocked occurrence only), keeping its slot. */
	public void retime(UUID scheduleId, Instant startsAt, Instant endsAt, boolean onPublicHoliday) {
		this.scheduleId = Objects.requireNonNull(scheduleId, "scheduleId");
		this.onPublicHoliday = onPublicHoliday;
		setTimes(startsAt, endsAt);
	}

	/** Gives up its slot, when a plan change removes it, so a later plan may use the slot again. */
	public void releaseSlot() {
		this.slot = null;
	}

	/** Adds an approved extension: it ends that much later. */
	public void extend(Duration extra) {
		if (!extra.isPositive()) {
			throw new IllegalArgumentException("An extension must be positive: " + extra);
		}
		this.extendedMinutes = Math.addExact(this.extendedMinutes, Math.toIntExact(extra.toMinutes()));
		this.endsAt = this.endsAt.plus(extra);
	}

	/**
	 * Records extensions this occurrence's times already include: a rescheduled visit's
	 * replacement keeps the old visit's length and so its extensions.
	 */
	public void carryExtension(Duration extension) {
		if (extension.isNegative()) {
			throw new IllegalArgumentException("An extension cannot be negative: " + extension);
		}
		if (extension.compareTo(Duration.between(this.startsAt, this.endsAt)) >= 0) {
			throw new IllegalArgumentException("An extension must be shorter than the occurrence: " + extension);
		}
		this.extendedMinutes = Math.toIntExact(extension.toMinutes());
	}

	/** Whether a recurring plan's unpaid hold skipped it (and releasing the hold restores it). */
	public boolean isHeldUnpaid() {
		return this.heldUnpaid;
	}

	/** When a plan's unpaid hold skipped it, while it is held; {@code null} otherwise. */
	public @Nullable Instant getHeldUnpaidAt() {
		return this.heldUnpaidAt;
	}

	/** Marks it skipped by a plan's unpaid hold at {@code at}. */
	public void holdUnpaid(Instant at) {
		this.heldUnpaid = true;
		this.heldUnpaidAt = Objects.requireNonNull(at, "at");
	}

	/** Marks it no longer held by a plan's unpaid hold (restored). */
	public void releaseUnpaidHold() {
		this.heldUnpaid = false;
		this.heldUnpaidAt = null;
	}

	/** Adds a lock; returns whether it was not there yet. */
	public boolean lock(LockReason reason) {
		return this.locks.add(Objects.requireNonNull(reason, "reason"));
	}

	/** Removes a lock; returns whether it was there. */
	public boolean unlock(LockReason reason) {
		return this.locks.remove(Objects.requireNonNull(reason, "reason"));
	}

	private void setTimes(Instant startsAt, Instant endsAt) {
		Objects.requireNonNull(startsAt, "startsAt");
		Objects.requireNonNull(endsAt, "endsAt");
		if (!endsAt.isAfter(startsAt)) {
			throw new IllegalArgumentException("An occurrence must end after it starts: " + startsAt + " to " + endsAt);
		}
		this.startsAt = startsAt;
		this.endsAt = endsAt;
	}

}
