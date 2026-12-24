package com.homeservice.api.scheduling.persistence;

import java.time.Duration;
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

import org.hibernate.annotations.JdbcType;
import org.hibernate.type.descriptor.jdbc.LocalDateJdbcType;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.scheduling.agreement.ChangeRequestKind;
import com.homeservice.api.scheduling.agreement.ChangeRequestStatus;
import com.homeservice.api.scheduling.policy.ChargeOutcome;
import com.homeservice.api.scheduling.policy.PolicyVersion;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * A change request (see the {@code change_requests} table). Made with the factory method of its
 * kind, so the kind-specific columns always match the kind. Its status changes only through the
 * change-request transition table.
 */
@Entity
@Table(name = "change_requests")
public class ChangeRequestEntity extends MarketScopedEntity {

	@Column(name = "agreement_id", nullable = false, updatable = false)
	private UUID agreementId;

	@Column(name = "occurrence_id", updatable = false)
	private @Nullable UUID occurrenceId;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, length = 20, updatable = false)
	private ChangeRequestKind kind;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private ChangeRequestStatus status;

	@Enumerated(EnumType.STRING)
	@Column(name = "requested_by_type", nullable = false, length = 20, updatable = false)
	private ActorType requestedByType;

	@Column(name = "requested_by_id", nullable = false, updatable = false)
	private String requestedById;

	@Column(name = "expires_at", nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(name = "new_starts_at", updatable = false)
	private @Nullable Instant newStartsAt;

	@Column(name = "new_ends_at", updatable = false)
	private @Nullable Instant newEndsAt;

	@Column(name = "extension_minutes", updatable = false)
	private @Nullable Integer extensionMinutes;

	@JdbcType(LocalDateJdbcType.class)
	@Column(name = "pause_starts_on", updatable = false)
	private @Nullable LocalDate pauseStartsOn;

	@JdbcType(LocalDateJdbcType.class)
	@Column(name = "pause_ends_on", updatable = false)
	private @Nullable LocalDate pauseEndsOn;

	@Column(name = "proposed_schedule_id", updatable = false)
	private @Nullable UUID proposedScheduleId;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "new_price_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "new_price_currency", length = 3))
	private @Nullable Money newAgreedPrice;

	@Column(name = "policy_type")
	private @Nullable String policyType;

	@Column(name = "policy_key")
	private @Nullable String policyKey;

	@Column(name = "policy_number")
	private @Nullable Integer policyNumber;

	@Column(name = "policy_content_hash")
	private @Nullable String policyContentHash;

	@Column(name = "evaluated_at")
	private @Nullable Instant evaluatedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "charge_outcome", length = 10)
	private @Nullable ChargeOutcome chargeOutcome;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "charge_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "charge_currency", length = 3))
	private @Nullable Money charge;

	@Column(name = "provider_compensated")
	private @Nullable Boolean providerCompensated;

	@Column(name = "replacement_occurrence_id")
	private @Nullable UUID replacementOccurrenceId;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "applied_at")
	private @Nullable Instant appliedAt;

	/** For JPA. */
	protected ChangeRequestEntity() {
		this.agreementId = new UUID(0, 0);
		this.kind = ChangeRequestKind.SKIP;
		this.status = ChangeRequestStatus.REQUESTED;
		this.requestedByType = ActorType.SYSTEM;
		this.requestedById = "";
		this.expiresAt = Instant.EPOCH;
	}

	private ChangeRequestEntity(UUID agreementId, @Nullable UUID occurrenceId, ChangeRequestKind kind,
			Actor requestedBy, Instant expiresAt) {
		this.agreementId = Objects.requireNonNull(agreementId, "agreementId");
		this.occurrenceId = occurrenceId;
		this.kind = kind;
		if (kind.targetsOccurrence() != (occurrenceId != null)) {
			throw new IllegalArgumentException(kind + " targets " + (kind.targetsOccurrence() ? "an occurrence" : "the agreement"));
		}
		this.status = ChangeRequestStatus.REQUESTED;
		this.requestedByType = requestedBy.type();
		this.requestedById = requestedBy.id();
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
	}

	public static ChangeRequestEntity reschedule(UUID agreementId, UUID occurrenceId, Actor requestedBy,
			Instant expiresAt, Instant newStartsAt, Instant newEndsAt) {
		ChangeRequestEntity request = new ChangeRequestEntity(agreementId, occurrenceId, ChangeRequestKind.RESCHEDULE,
				requestedBy, expiresAt);
		if (!newEndsAt.isAfter(newStartsAt)) {
			throw new IllegalArgumentException("The new end must be after the new start");
		}
		request.newStartsAt = newStartsAt;
		request.newEndsAt = newEndsAt;
		return request;
	}

	public static ChangeRequestEntity skip(UUID agreementId, UUID occurrenceId, Actor requestedBy, Instant expiresAt) {
		return new ChangeRequestEntity(agreementId, occurrenceId, ChangeRequestKind.SKIP, requestedBy, expiresAt);
	}

	public static ChangeRequestEntity pause(UUID agreementId, Actor requestedBy, Instant expiresAt, LocalDate startsOn,
			LocalDate endsOn) {
		ChangeRequestEntity request = new ChangeRequestEntity(agreementId, null, ChangeRequestKind.PAUSE, requestedBy,
				expiresAt);
		request.pauseStartsOn = Objects.requireNonNull(startsOn, "startsOn");
		request.pauseEndsOn = Objects.requireNonNull(endsOn, "endsOn");
		return request;
	}

	public static ChangeRequestEntity extension(UUID agreementId, UUID occurrenceId, Actor requestedBy,
			Instant expiresAt, Duration extra) {
		ChangeRequestEntity request = new ChangeRequestEntity(agreementId, occurrenceId, ChangeRequestKind.EXTENSION,
				requestedBy, expiresAt);
		request.extensionMinutes = Math.toIntExact(extra.toMinutes());
		return request;
	}

	/** @param newAgreedPrice aligned to {@code currency}, or {@code null} to keep the price */
	public static ChangeRequestEntity scopeChange(UUID agreementId, Actor requestedBy, Instant expiresAt,
			UUID proposedScheduleId, @Nullable Money newAgreedPrice, @Nullable CurrencyDefinition currency) {
		ChangeRequestEntity request = new ChangeRequestEntity(agreementId, null, ChangeRequestKind.SCOPE_CHANGE,
				requestedBy, expiresAt);
		request.proposedScheduleId = Objects.requireNonNull(proposedScheduleId, "proposedScheduleId");
		if (newAgreedPrice != null) {
			request.newAgreedPrice = newAgreedPrice.requireAligned(Objects.requireNonNull(currency, "currency"));
		}
		return request;
	}

	public static ChangeRequestEntity replacement(UUID agreementId, Actor requestedBy, Instant expiresAt) {
		return new ChangeRequestEntity(agreementId, null, ChangeRequestKind.REPLACEMENT, requestedBy, expiresAt);
	}

	/**
	 * Records the policy evaluation the request was recorded with.
	 * @param charge aligned to {@code currency}, or {@code null} when the kind has no charge
	 */
	public void recordEvaluation(PolicyVersion policy, Instant evaluatedAt, @Nullable ChargeOutcome outcome,
			@Nullable Money charge, @Nullable CurrencyDefinition currency, @Nullable Boolean providerCompensated) {
		if (outcome == ChargeOutcome.NOT_ALLOWED) {
			throw new IllegalArgumentException("A request the policy does not allow is not recorded");
		}
		this.policyType = policy.ref().type();
		this.policyKey = policy.ref().key();
		this.policyNumber = policy.ref().number();
		this.policyContentHash = policy.contentHash();
		this.evaluatedAt = Objects.requireNonNull(evaluatedAt, "evaluatedAt");
		this.chargeOutcome = outcome;
		this.charge = (charge != null) ? charge.requireAligned(Objects.requireNonNull(currency, "currency")) : null;
		this.providerCompensated = providerCompensated;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getAgreementId() {
		return this.agreementId;
	}

	public @Nullable UUID getOccurrenceId() {
		return this.occurrenceId;
	}

	public ChangeRequestKind getKind() {
		return this.kind;
	}

	public ChangeRequestStatus getStatus() {
		return this.status;
	}

	public Actor getRequestedBy() {
		return new Actor(this.requestedByType, this.requestedById);
	}

	public Instant getExpiresAt() {
		return this.expiresAt;
	}

	public @Nullable Instant getNewStartsAt() {
		return this.newStartsAt;
	}

	public @Nullable Instant getNewEndsAt() {
		return this.newEndsAt;
	}

	public @Nullable Duration getExtension() {
		return (this.extensionMinutes != null) ? Duration.ofMinutes(this.extensionMinutes) : null;
	}

	public @Nullable LocalDate getPauseStartsOn() {
		return this.pauseStartsOn;
	}

	public @Nullable LocalDate getPauseEndsOn() {
		return this.pauseEndsOn;
	}

	public @Nullable UUID getProposedScheduleId() {
		return this.proposedScheduleId;
	}

	public @Nullable Money getNewAgreedPrice() {
		return this.newAgreedPrice;
	}

	public @Nullable PolicyVersion getPolicy() {
		if (this.policyType == null || this.policyKey == null || this.policyNumber == null
				|| this.policyContentHash == null) {
			return null;
		}
		return new PolicyVersion(new ConfigVersionRef(this.policyType, this.policyKey, this.policyNumber),
				this.policyContentHash);
	}

	public @Nullable Instant getEvaluatedAt() {
		return this.evaluatedAt;
	}

	public @Nullable ChargeOutcome getChargeOutcome() {
		return this.chargeOutcome;
	}

	public @Nullable Money getCharge() {
		return this.charge;
	}

	public @Nullable Boolean getProviderCompensated() {
		return this.providerCompensated;
	}

	public @Nullable UUID getReplacementOccurrenceId() {
		return this.replacementOccurrenceId;
	}

	public @Nullable Instant getDecidedAt() {
		return this.decidedAt;
	}

	public @Nullable Instant getAppliedAt() {
		return this.appliedAt;
	}

	/**
	 * Stores the status a transition reached, and when: a decision or expiry sets
	 * {@code decidedAt}, applying sets {@code appliedAt}. Only the scheduling services call this.
	 */
	public void moveTo(ChangeRequestStatus status, Instant at) {
		this.status = Objects.requireNonNull(status, "status");
		switch (status) {
			case APPROVED, DECLINED, EXPIRED -> this.decidedAt = at;
			case APPLIED -> this.appliedAt = at;
			case REQUESTED -> {
			}
		}
	}

	/** The occurrence an applied reschedule created. */
	public void recordReplacementOccurrence(UUID occurrenceId) {
		this.replacementOccurrenceId = Objects.requireNonNull(occurrenceId, "occurrenceId");
	}

}
