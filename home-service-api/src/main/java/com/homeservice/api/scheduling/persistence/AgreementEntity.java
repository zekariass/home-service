package com.homeservice.api.scheduling.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyEnumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.HolidayRule;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.scheduling.policy.PolicyVersion;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * An agreement (Design §4.3): what the customer bought. Its status changes only through the
 * agreement transition table, in the scheduling module's services.
 */
@Entity
@Table(name = "agreements")
public class AgreementEntity extends MarketScopedEntity {

	@Column(name = "reference", nullable = false, length = 16, updatable = false)
	private String reference;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, length = 20, updatable = false)
	private AgreementKind kind;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private AgreementStatus status;

	@Column(name = "offer_id", nullable = false, updatable = false)
	private UUID offerId;

	@Column(name = "offer_version", nullable = false, updatable = false)
	private int offerVersion;

	@Column(name = "payer_customer_id", nullable = false, updatable = false)
	private UUID payerCustomerId;

	@Column(name = "recipient_customer_id", nullable = false, updatable = false)
	private UUID recipientCustomerId;

	@Column(name = "business_account_id", updatable = false)
	private @Nullable UUID businessAccountId;

	@Column(name = "policy_key", nullable = false, length = 200, updatable = false)
	private String policyKey;

	@Column(name = "time_zone", nullable = false, updatable = false)
	private ZoneId timeZone;

	@Enumerated(EnumType.STRING)
	@Column(name = "holiday_rule", nullable = false, length = 30)
	private HolidayRule holidayRule;

	@Embedded
	@AttributeOverride(name = "amount",
			column = @Column(name = "agreed_price_amount", nullable = false, precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "agreed_price_currency", nullable = false, length = 3))
	private Money agreedPrice;

	/** Where the service is; null for an agreement made without one (before Plan P1.SL). */
	@Embedded
	private @Nullable ServiceLocationSnapshot serviceLocation;

	/** What the job is; null for an agreement made without one (before Plan P1.SL2). */
	@Embedded
	private @Nullable JobDetailsSnapshot jobDetails;

	@Column(name = "generated_until")
	private @Nullable Instant generatedUntil;

	@Column(name = "next_generation_at")
	private @Nullable Instant nextGenerationAt;

	@Column(name = "generation_number", nullable = false)
	private int generationNumber;

	/**
	 * A recurring plan's visits from this local date on are on hold, because a cycle invoice stayed
	 * unpaid past its grace period (Design §6.3, Plan P1.R1); {@code null} when nothing is on hold.
	 */
	@Column(name = "unpaid_hold_from")
	private @Nullable LocalDate unpaidHoldFrom;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "agreement_policies", joinColumns = @JoinColumn(name = "agreement_id"))
	@MapKeyEnumerated(EnumType.STRING)
	@MapKeyColumn(name = "policy_kind", length = 20)
	private Map<PolicyKind, StoredPolicyVersion> policies = new HashMap<>();

	/** For JPA. */
	protected AgreementEntity() {
		this.reference = "";
		this.kind = AgreementKind.ONE_TIME_ORDER;
		this.status = AgreementStatus.AWAITING_PAYMENT;
		this.offerId = new UUID(0, 0);
		this.payerCustomerId = new UUID(0, 0);
		this.recipientCustomerId = new UUID(0, 0);
		this.policyKey = "";
		this.timeZone = ZoneId.of("UTC");
		this.holidayRule = HolidayRule.KEEP;
		this.agreedPrice = Money.zero("XXX");
	}

	/**
	 * A new agreement, awaiting payment.
	 * @param agreedPrice aligned to {@code currency}, which must be its currency
	 * @param policies the policy version of each kind in force now
	 * @param serviceLocation where the service is, taken now; never changes afterwards
	 * @param jobDetails what the job is, taken now; never changes afterwards
	 */
	public AgreementEntity(String reference, AgreementKind kind, UUID offerId, int offerVersion, UUID payerCustomerId,
			UUID recipientCustomerId, @Nullable UUID businessAccountId, String policyKey, ZoneId timeZone,
			HolidayRule holidayRule, Money agreedPrice, CurrencyDefinition currency,
			Map<PolicyKind, PolicyVersion> policies, @Nullable ServiceLocationSnapshot serviceLocation,
			@Nullable JobDetailsSnapshot jobDetails) {
		this.reference = Objects.requireNonNull(reference, "reference");
		this.kind = Objects.requireNonNull(kind, "kind");
		this.status = AgreementStatus.AWAITING_PAYMENT;
		this.offerId = Objects.requireNonNull(offerId, "offerId");
		this.offerVersion = offerVersion;
		this.payerCustomerId = Objects.requireNonNull(payerCustomerId, "payerCustomerId");
		this.recipientCustomerId = Objects.requireNonNull(recipientCustomerId, "recipientCustomerId");
		this.businessAccountId = businessAccountId;
		this.policyKey = Objects.requireNonNull(policyKey, "policyKey");
		this.timeZone = Objects.requireNonNull(timeZone, "timeZone");
		this.holidayRule = Objects.requireNonNull(holidayRule, "holidayRule");
		this.agreedPrice = agreedPrice.requireAligned(currency);
		policies.forEach((policyKind, version) -> this.policies.put(policyKind, new StoredPolicyVersion(version)));
		this.serviceLocation = serviceLocation;
		this.jobDetails = jobDetails;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public String getReference() {
		return this.reference;
	}

	public AgreementKind getKind() {
		return this.kind;
	}

	public AgreementStatus getStatus() {
		return this.status;
	}

	public UUID getOfferId() {
		return this.offerId;
	}

	public int getOfferVersion() {
		return this.offerVersion;
	}

	public UUID getPayerCustomerId() {
		return this.payerCustomerId;
	}

	public UUID getRecipientCustomerId() {
		return this.recipientCustomerId;
	}

	public @Nullable UUID getBusinessAccountId() {
		return this.businessAccountId;
	}

	public String getPolicyKey() {
		return this.policyKey;
	}

	public ZoneId getTimeZone() {
		return this.timeZone;
	}

	public HolidayRule getHolidayRule() {
		return this.holidayRule;
	}

	public Money getAgreedPrice() {
		return this.agreedPrice;
	}

	/** Where the service is, as taken when the agreement was made; empty if it was made without one. */
	public Optional<ServiceLocationSnapshot> serviceLocation() {
		return Optional.ofNullable(this.serviceLocation);
	}

	/** What the job is, as taken when the agreement was made; empty if it was made without one. */
	public Optional<JobDetailsSnapshot> jobDetails() {
		return Optional.ofNullable(this.jobDetails);
	}

	public @Nullable Instant getGeneratedUntil() {
		return this.generatedUntil;
	}

	public @Nullable Instant getNextGenerationAt() {
		return this.nextGenerationAt;
	}

	public int getGenerationNumber() {
		return this.generationNumber;
	}

	public @Nullable LocalDate getUnpaidHoldFrom() {
		return this.unpaidHoldFrom;
	}

	/** The policy versions it holds, by kind. */
	public Map<PolicyKind, PolicyVersion> policies() {
		Map<PolicyKind, PolicyVersion> versions = new EnumMap<>(PolicyKind.class);
		this.policies.forEach((policyKind, stored) -> versions.put(policyKind, stored.toPolicyVersion()));
		return versions;
	}

	/** The policy version of one kind it holds, if one was in force when it was created. */
	public Optional<PolicyVersion> policy(PolicyKind policyKind) {
		return Optional.ofNullable(this.policies.get(policyKind)).map(StoredPolicyVersion::toPolicyVersion);
	}

	/** Stores the status a transition reached. Only the scheduling services call this. */
	public void moveTo(AgreementStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** A new agreed price, from an applied scope change. */
	public void reprice(Money agreedPrice, CurrencyDefinition currency) {
		this.agreedPrice = agreedPrice.requireAligned(currency);
	}

	/**
	 * Records a generation run: slots before {@code generatedUntil} have occurrences, and the next
	 * run is due at {@code nextGenerationAt} ({@code null} for none). Counts the run.
	 */
	public void recordGeneration(Instant generatedUntil, @Nullable Instant nextGenerationAt) {
		this.generatedUntil = Objects.requireNonNull(generatedUntil, "generatedUntil");
		this.nextGenerationAt = nextGenerationAt;
		this.generationNumber++;
	}

	/**
	 * Puts the visits from {@code from} on (local dates) on hold for an unpaid cycle, or releases the
	 * hold ({@code null}). Only {@code AgreementService.setUnpaidHold} calls this.
	 */
	public void holdUnpaidFrom(@Nullable LocalDate from) {
		this.unpaidHoldFrom = from;
	}

	/** Stops rolling generation, for an agreement that has ended. */
	public void stopGeneration() {
		this.nextGenerationAt = null;
	}

}
