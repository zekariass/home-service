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

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.promotions.DiscountType;
import com.homeservice.api.promotions.PromotionKind;
import com.homeservice.api.promotions.PromotionStatus;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A promotion of the market: a CODE promotion's terms or a REFERRAL programme's, its status and
 * who made and approved it. Lists (names, service codes, items, makers) are JSON text, written and
 * read by the module's codec. The code's usage counter ({@code uses_counted}) is not mapped: it is
 * changed only by single conditional UPDATEs ({@link PromotionCounters}), never through this
 * entity. Change the status only through the promotion's transition table.
 */
@Entity
@Table(name = "promotions")
public class PromotionEntity extends MarketScopedEntity {

	@Column(name = "reference", nullable = false, updatable = false)
	private String reference;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, updatable = false)
	private PromotionKind kind;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private PromotionStatus status;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "currency", nullable = false, updatable = false, length = 3)
	private String currency;

	@Column(name = "names", nullable = false)
	private String names;

	@Column(name = "code")
	private @Nullable String code;

	@Enumerated(EnumType.STRING)
	@Column(name = "discount_type")
	private @Nullable DiscountType discountType;

	@Column(name = "discount_percent", precision = 7, scale = 4)
	private @Nullable BigDecimal discountPercent;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "maximum_discount_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "maximum_discount_currency", length = 3))
	private @Nullable Money maximumDiscount;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "fixed_amount_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "fixed_amount_currency", length = 3))
	private @Nullable Money fixedAmount;

	@Column(name = "eligibility_first_booking")
	private @Nullable Boolean eligibilityFirstBooking;

	@Column(name = "eligibility_service_codes")
	private @Nullable String eligibilityServiceCodes;

	@Column(name = "eligibility_items")
	private @Nullable String eligibilityItems;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "minimum_spend_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "minimum_spend_currency", length = 3))
	private @Nullable Money minimumSpend;

	@Column(name = "usage_limit")
	private @Nullable Integer usageLimit;

	@Column(name = "usage_limit_per_customer")
	private @Nullable Integer usageLimitPerCustomer;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "referrer_reward_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "referrer_reward_currency", length = 3))
	private @Nullable Money referrerReward;

	@Embedded
	@AttributeOverride(name = "amount", column = @Column(name = "referred_reward_amount", precision = 19, scale = 4))
	@AttributeOverride(name = "currency", column = @Column(name = "referred_reward_currency", length = 3))
	private @Nullable Money referredReward;

	@Column(name = "reward_expiry_days")
	private @Nullable Integer rewardExpiryDays;

	@Column(name = "claim_window_days")
	private @Nullable Integer claimWindowDays;

	@Column(name = "max_claims_per_referrer")
	private @Nullable Integer maxClaimsPerReferrer;

	@Column(name = "valid_from")
	private @Nullable Instant validFrom;

	@Column(name = "valid_until")
	private @Nullable Instant validUntil;

	@Column(name = "maker_ids", nullable = false)
	private String makerIds;

	@Column(name = "created_by_staff_id", nullable = false, updatable = false)
	private UUID createdByStaffId;

	@Column(name = "submitted_at")
	private @Nullable Instant submittedAt;

	@Column(name = "approved_by_staff_id")
	private @Nullable UUID approvedByStaffId;

	@Column(name = "approved_at")
	private @Nullable Instant approvedAt;

	@Column(name = "ended_at")
	private @Nullable Instant endedAt;

	@Column(name = "staff_note", length = 500)
	private @Nullable String staffNote;

	protected PromotionEntity() {
		this.reference = "";
		this.kind = PromotionKind.CODE;
		this.status = PromotionStatus.DRAFT;
		this.currency = "";
		this.names = "[]";
		this.makerIds = "[]";
		this.createdByStaffId = new UUID(0, 0);
	}

	/** A new DRAFT promotion, in the market's currency; its terms are set with {@link #replaceTerms}. */
	public PromotionEntity(String reference, PromotionKind kind, String currency, UUID createdByStaffId,
			String makerIds) {
		this.reference = Objects.requireNonNull(reference, "reference");
		this.kind = Objects.requireNonNull(kind, "kind");
		this.status = PromotionStatus.DRAFT;
		this.currency = Objects.requireNonNull(currency, "currency");
		this.names = "[]";
		this.createdByStaffId = Objects.requireNonNull(createdByStaffId, "createdByStaffId");
		this.makerIds = Objects.requireNonNull(makerIds, "makerIds");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/**
	 * Replaces every term of a DRAFT. Each amount must be aligned to {@code definition}, the
	 * promotion's currency.
	 */
	public void replaceTerms(CurrencyDefinition definition, String names, @Nullable String code,
			@Nullable DiscountType discountType, @Nullable BigDecimal discountPercent, @Nullable Money maximumDiscount,
			@Nullable Money fixedAmount, @Nullable Boolean firstBookingOnly, @Nullable String serviceCodes,
			@Nullable String items, @Nullable Money minimumSpend, @Nullable Integer usageLimit,
			@Nullable Integer usageLimitPerCustomer, @Nullable Money referrerReward, @Nullable Money referredReward,
			@Nullable Integer rewardExpiryDays, @Nullable Integer claimWindowDays,
			@Nullable Integer maxClaimsPerReferrer, @Nullable Instant validFrom, @Nullable Instant validUntil) {
		if (!definition.code().equals(this.currency)) {
			throw new IllegalArgumentException("Terms in another currency than the promotion's");
		}
		this.names = Objects.requireNonNull(names, "names");
		this.code = code;
		this.discountType = discountType;
		this.discountPercent = discountPercent;
		this.maximumDiscount = aligned(maximumDiscount, definition);
		this.fixedAmount = aligned(fixedAmount, definition);
		this.eligibilityFirstBooking = firstBookingOnly;
		this.eligibilityServiceCodes = serviceCodes;
		this.eligibilityItems = items;
		this.minimumSpend = aligned(minimumSpend, definition);
		this.usageLimit = usageLimit;
		this.usageLimitPerCustomer = usageLimitPerCustomer;
		this.referrerReward = aligned(referrerReward, definition);
		this.referredReward = aligned(referredReward, definition);
		this.rewardExpiryDays = rewardExpiryDays;
		this.claimWindowDays = claimWindowDays;
		this.maxClaimsPerReferrer = maxClaimsPerReferrer;
		this.validFrom = validFrom;
		this.validUntil = validUntil;
	}

	private static @Nullable Money aligned(@Nullable Money money, CurrencyDefinition definition) {
		return (money == null) ? null : money.requireAligned(definition);
	}

	/** Records the staff who created, edited or submitted it (JSON array of IDs). */
	public void recordMakers(String makerIds) {
		this.makerIds = Objects.requireNonNull(makerIds, "makerIds");
	}

	/** Sets the status a transition table returned, with what that transition records. */
	public void changeStatus(PromotionStatus to) {
		this.status = Objects.requireNonNull(to, "to");
	}

	public void recordSubmission(Instant at) {
		this.submittedAt = at;
	}

	public void recordApproval(UUID approvedBy, Instant at) {
		this.approvedByStaffId = approvedBy;
		this.approvedAt = at;
	}

	public void recordEnd(Instant at) {
		this.endedAt = at;
	}

	/** The latest staff note, kept on the record only (never logged). */
	public void noteByStaff(@Nullable String note) {
		if (note != null) {
			this.staffNote = note;
		}
	}

	public String getReference() {
		return this.reference;
	}

	public PromotionKind getKind() {
		return this.kind;
	}

	public PromotionStatus getStatus() {
		return this.status;
	}

	public String getCurrency() {
		return this.currency;
	}

	public String getNames() {
		return this.names;
	}

	public @Nullable String getCode() {
		return this.code;
	}

	public @Nullable DiscountType getDiscountType() {
		return this.discountType;
	}

	public @Nullable BigDecimal getDiscountPercent() {
		return this.discountPercent;
	}

	public @Nullable Money getMaximumDiscount() {
		return this.maximumDiscount;
	}

	public @Nullable Money getFixedAmount() {
		return this.fixedAmount;
	}

	public @Nullable Boolean getEligibilityFirstBooking() {
		return this.eligibilityFirstBooking;
	}

	public @Nullable String getEligibilityServiceCodes() {
		return this.eligibilityServiceCodes;
	}

	public @Nullable String getEligibilityItems() {
		return this.eligibilityItems;
	}

	public @Nullable Money getMinimumSpend() {
		return this.minimumSpend;
	}

	public @Nullable Integer getUsageLimit() {
		return this.usageLimit;
	}

	public @Nullable Integer getUsageLimitPerCustomer() {
		return this.usageLimitPerCustomer;
	}

	public @Nullable Money getReferrerReward() {
		return this.referrerReward;
	}

	public @Nullable Money getReferredReward() {
		return this.referredReward;
	}

	public @Nullable Integer getRewardExpiryDays() {
		return this.rewardExpiryDays;
	}

	public @Nullable Integer getClaimWindowDays() {
		return this.claimWindowDays;
	}

	public @Nullable Integer getMaxClaimsPerReferrer() {
		return this.maxClaimsPerReferrer;
	}

	public @Nullable Instant getValidFrom() {
		return this.validFrom;
	}

	public @Nullable Instant getValidUntil() {
		return this.validUntil;
	}

	public String getMakerIds() {
		return this.makerIds;
	}

	public UUID getCreatedByStaffId() {
		return this.createdByStaffId;
	}

	public @Nullable Instant getSubmittedAt() {
		return this.submittedAt;
	}

	public @Nullable UUID getApprovedByStaffId() {
		return this.approvedByStaffId;
	}

	public @Nullable Instant getApprovedAt() {
		return this.approvedAt;
	}

	public @Nullable Instant getEndedAt() {
		return this.endedAt;
	}

	public @Nullable String getStaffNote() {
		return this.staffNote;
	}

	/** Without the terms or the note. */
	@Override
	public String toString() {
		return "PromotionEntity[id=" + getId() + ", kind=" + this.kind + ", status=" + this.status + "]";
	}

}
