package com.homeservice.api.promotions.persistence;

import java.time.Duration;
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

import com.homeservice.api.promotions.GoodwillReason;
import com.homeservice.api.promotions.RevocationReason;
import com.homeservice.api.promotions.ServiceCreditGrantStatus;
import com.homeservice.api.promotions.ServiceCreditSource;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One grant of service credit in a customer's credit account (promotions.yaml
 * AdminServiceCreditGrant): its amount, what remains of it, what HELD discounts reserve of it, its
 * source and its expiry. Changed only under the account's lock (LOCK ORDER step 3), and the status
 * only through the grant's transition table. Every amount is in the account's currency, aligned to
 * its decimals; the database's CHECKs keep {@code 0 <= held <= remaining <= amount}.
 */
@Entity
@Table(name = "service_credit_grants")
public class ServiceCreditGrantEntity extends MarketScopedEntity {

	@Column(name = "account_id", nullable = false, updatable = false)
	private UUID accountId;

	@Column(name = "customer_id", nullable = false, updatable = false)
	private UUID customerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "source", nullable = false, updatable = false)
	private ServiceCreditSource source;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private ServiceCreditGrantStatus status;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false))
	@AttributeOverride(name = "currency",
			column = @Column(name = "amount_currency", nullable = false, length = 3, updatable = false))
	private Money amount;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "remaining_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "remaining_currency", nullable = false, length = 3))
	private Money remaining;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "held_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "held_currency", nullable = false, length = 3))
	private Money held;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "ended_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "ended_currency", length = 3))
	private @Nullable Money ended;

	@Enumerated(EnumType.STRING)
	@Column(name = "goodwill_reason", updatable = false)
	private @Nullable GoodwillReason goodwillReason;

	@Column(name = "source_reference", updatable = false)
	private @Nullable UUID sourceReference;

	@Column(name = "idempotency_key", updatable = false, length = 100)
	private @Nullable String idempotencyKey;

	@Column(name = "granted_by_staff_id", updatable = false)
	private @Nullable UUID grantedByStaffId;

	@Column(name = "decided_by_staff_id")
	private @Nullable UUID decidedByStaffId;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "expiry_days", nullable = false, updatable = false)
	private int expiryDays;

	@Column(name = "activated_at")
	private @Nullable Instant activatedAt;

	@Column(name = "expires_at")
	private @Nullable Instant expiresAt;

	@Column(name = "ended_at")
	private @Nullable Instant endedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "revocation_reason")
	private @Nullable RevocationReason revocationReason;

	@Column(name = "staff_note", length = 500)
	private @Nullable String staffNote;

	protected ServiceCreditGrantEntity() {
		this.accountId = new UUID(0, 0);
		this.customerId = new UUID(0, 0);
		this.source = ServiceCreditSource.GOODWILL;
		this.status = ServiceCreditGrantStatus.ACTIVE;
		this.amount = Money.zero("XXX");
		this.remaining = this.amount;
		this.held = this.amount;
	}

	/**
	 * A new grant, ACTIVE from {@code activatedAt} for {@code expiryDays}, or PENDING_APPROVAL (with
	 * {@code activatedAt} null) until a checker approves it.
	 * @param amount positive, aligned to {@code currency}
	 * @param goodwillReason and {@code grantedByStaffId}: for a GOODWILL grant only
	 * @param sourceReference the record it came from; required for every source but GOODWILL
	 */
	public ServiceCreditGrantEntity(UUID accountId, UUID customerId, ServiceCreditSource source, Money amount,
			CurrencyDefinition currency, int expiryDays, @Nullable Instant activatedAt,
			@Nullable GoodwillReason goodwillReason, @Nullable UUID grantedByStaffId, @Nullable UUID sourceReference,
			@Nullable String idempotencyKey, @Nullable String staffNote) {
		this.accountId = Objects.requireNonNull(accountId, "accountId");
		this.customerId = Objects.requireNonNull(customerId, "customerId");
		this.source = Objects.requireNonNull(source, "source");
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("A grant takes a positive amount");
		}
		this.amount = amount.requireAligned(currency);
		this.remaining = this.amount;
		this.held = Money.zero(currency.code());
		if (expiryDays < 1 || expiryDays > 3650) {
			throw new IllegalArgumentException("A grant expires after 1 to 3650 days");
		}
		this.expiryDays = expiryDays;
		if ((source == ServiceCreditSource.GOODWILL) != (goodwillReason != null && grantedByStaffId != null)) {
			throw new IllegalArgumentException("A goodwill grant, and only one, has a reason and a granting staff member");
		}
		if (source != ServiceCreditSource.GOODWILL && (sourceReference == null || activatedAt == null)) {
			throw new IllegalArgumentException("A system grant has a source reference and is active at once");
		}
		this.goodwillReason = goodwillReason;
		this.grantedByStaffId = grantedByStaffId;
		this.sourceReference = sourceReference;
		this.idempotencyKey = idempotencyKey;
		this.staffNote = staffNote;
		if (activatedAt == null) {
			this.status = ServiceCreditGrantStatus.PENDING_APPROVAL;
		}
		else {
			this.status = ServiceCreditGrantStatus.ACTIVE;
			activate(activatedAt);
		}
	}

	/**
	 * The credit an applied discount spent of {@code original}, given back as a new ACTIVE grant
	 * (source RESTORED) that keeps the original grant's expiry (Q12).
	 * @param discountId the restored discount, the new grant's source reference
	 * @throws IllegalArgumentException once the original grant's expiry has passed
	 */
	public static ServiceCreditGrantEntity restored(ServiceCreditGrantEntity original, Money amount,
			CurrencyDefinition currency, UUID discountId, String idempotencyKey, Instant at) {
		Instant expiresAt = Objects.requireNonNull(original.expiresAt, "expiresAt");
		if (!at.isBefore(expiresAt)) {
			throw new IllegalArgumentException("Nothing is restored once the original grant has expired");
		}
		ServiceCreditGrantEntity grant = new ServiceCreditGrantEntity(original.accountId, original.customerId,
				ServiceCreditSource.RESTORED, amount, currency, original.expiryDays, at, null, null, discountId,
				idempotencyKey, null);
		grant.expiresAt = expiresAt;
		return grant;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/** PENDING_APPROVAL -approve-> ACTIVE (the table's {@code to}): expires {@code expiryDays} after now. */
	public void recordApproval(ServiceCreditGrantStatus to, UUID checkerId, Instant at) {
		this.status = Objects.requireNonNull(to, "to");
		this.decidedByStaffId = Objects.requireNonNull(checkerId, "checkerId");
		this.decidedAt = Objects.requireNonNull(at, "at");
		activate(at);
	}

	/** PENDING_APPROVAL -reject-> REJECTED (the table's {@code to}). */
	public void recordRejection(ServiceCreditGrantStatus to, UUID checkerId, Instant at) {
		this.status = Objects.requireNonNull(to, "to");
		this.decidedByStaffId = Objects.requireNonNull(checkerId, "checkerId");
		this.decidedAt = Objects.requireNonNull(at, "at");
		this.remaining = Money.zero(this.amount.currency());
	}

	private void activate(Instant at) {
		this.activatedAt = at;
		this.expiresAt = at.plus(Duration.ofDays(this.expiryDays));
	}

	/** Reserves part of what remains for a HELD discount. */
	public void hold(Money part) {
		requirePositive(part);
		Money now = this.held.plus(part);
		if (this.status != ServiceCreditGrantStatus.ACTIVE || now.isGreaterThan(this.remaining)) {
			throw new IllegalStateException("Grant " + getId() + " cannot hold more than remains of it");
		}
		this.held = now;
	}

	/** Gives back a part a released discount reserved. */
	public void release(Money part) {
		requirePositive(part);
		Money now = this.held.minus(part);
		if (now.isNegative()) {
			throw new IllegalStateException("Grant " + getId() + " has no such held part");
		}
		this.held = now;
	}

	/** Spends a held part: its discount became a credit note. */
	public void spend(Money part) {
		requirePositive(part);
		Money heldNow = this.held.minus(part);
		if (heldNow.isNegative()) {
			throw new IllegalStateException("Grant " + getId() + " has no such held part to spend");
		}
		this.held = heldNow;
		this.remaining = this.remaining.minus(part);
	}

	/** ACTIVE -use-up-> EXHAUSTED (the table's {@code to}), with nothing remaining. */
	public void recordUsedUp(ServiceCreditGrantStatus to) {
		if (this.remaining.isPositive() || this.held.isPositive()) {
			throw new IllegalStateException("Grant " + getId() + " still has credit");
		}
		this.status = Objects.requireNonNull(to, "to");
	}

	/**
	 * ACTIVE -expire-> EXPIRED or -revoke-> REVOKED (the table's {@code to}): what remained is
	 * forfeited or removed. The holds on it are released first.
	 */
	public void recordEnd(ServiceCreditGrantStatus to, @Nullable RevocationReason reason, Instant at) {
		if (this.held.isPositive()) {
			throw new IllegalStateException("Grant " + getId() + " still has held parts");
		}
		this.status = Objects.requireNonNull(to, "to");
		this.ended = this.remaining;
		this.remaining = Money.zero(this.amount.currency());
		this.endedAt = Objects.requireNonNull(at, "at");
		this.revocationReason = reason;
	}

	public void noteByStaff(@Nullable String note) {
		if (note != null) {
			this.staffNote = note;
		}
	}

	private static void requirePositive(Money part) {
		if (!part.isPositive()) {
			throw new IllegalArgumentException("A positive part");
		}
	}

	/** What can be held now: what remains less what is held. */
	public Money available() {
		return this.remaining.minus(this.held);
	}

	public UUID getAccountId() {
		return this.accountId;
	}

	public UUID getCustomerId() {
		return this.customerId;
	}

	public ServiceCreditSource getSource() {
		return this.source;
	}

	public ServiceCreditGrantStatus getStatus() {
		return this.status;
	}

	public Money getAmount() {
		return this.amount;
	}

	public Money getRemaining() {
		return this.remaining;
	}

	public Money getHeld() {
		return this.held;
	}

	public @Nullable Money getEnded() {
		return this.ended;
	}

	public @Nullable GoodwillReason getGoodwillReason() {
		return this.goodwillReason;
	}

	public @Nullable UUID getSourceReference() {
		return this.sourceReference;
	}

	public @Nullable String getIdempotencyKey() {
		return this.idempotencyKey;
	}

	public @Nullable UUID getGrantedByStaffId() {
		return this.grantedByStaffId;
	}

	public @Nullable UUID getDecidedByStaffId() {
		return this.decidedByStaffId;
	}

	public @Nullable Instant getDecidedAt() {
		return this.decidedAt;
	}

	public int getExpiryDays() {
		return this.expiryDays;
	}

	public @Nullable Instant getActivatedAt() {
		return this.activatedAt;
	}

	public @Nullable Instant getExpiresAt() {
		return this.expiresAt;
	}

	public @Nullable Instant getEndedAt() {
		return this.endedAt;
	}

	public @Nullable RevocationReason getRevocationReason() {
		return this.revocationReason;
	}

	public boolean hasStaffNote() {
		return this.staffNote != null;
	}

	/** Without amounts or the note. */
	@Override
	public String toString() {
		return "ServiceCreditGrantEntity[id=" + getId() + ", source=" + this.source + ", status=" + this.status + "]";
	}

}
