package com.homeservice.api.booking.persistence;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.booking.OfferStatus;
import com.homeservice.api.booking.PolicyRef;
import com.homeservice.api.booking.ProviderArrangement;
import com.homeservice.api.booking.ProviderArrangementKind;
import com.homeservice.api.booking.ScopeItem;
import com.homeservice.api.pricing.PriceCondition;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import tools.jackson.databind.node.ObjectNode;

/**
 * One version of an offer: a row of {@code offer_versions}. A draft's terms can be replaced
 * ({@link #replaceTerms}); once sent, they never change (a change is a new version). Its status
 * changes only through booking's offer-version transition table, with {@link #moveTo}.
 */
@Entity
@Table(name = "offer_versions")
public class OfferVersionEntity extends MarketScopedEntity {

	@Column(name = "offer_id", nullable = false, updatable = false)
	private UUID offerId;

	@Column(name = "number", nullable = false, updatable = false)
	private int number;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private OfferStatus status;

	@Enumerated(EnumType.STRING)
	@Column(name = "agreement_kind", nullable = false, length = 20)
	private AgreementKind agreementKind;

	@Column(name = "service_code", nullable = false, updatable = false, length = 60)
	private String serviceCode;

	@Column(name = "variant_code", nullable = false, length = 60)
	private String variantCode;

	@Convert(converter = ScheduleConverter.class)
	@Column(name = "schedule", nullable = false)
	private ScheduleRule schedule;

	@Column(name = "time_zone", nullable = false)
	private ZoneId timeZone;

	@Column(name = "form_number", nullable = false)
	private int formNumber;

	@Column(name = "form_version_id", nullable = false)
	private UUID formVersionId;

	@Convert(converter = AnswersConverter.class)
	@Column(name = "answers", nullable = false)
	private ObjectNode answers;

	@Convert(converter = ConditionsConverter.class)
	@Column(name = "conditions", nullable = false, length = 200)
	private Set<PriceCondition> conditions;

	@Column(name = "price_snapshot_id", nullable = false)
	private UUID priceSnapshotId;

	@Column(name = "pay_book_key")
	private @Nullable String payBookKey;

	@Column(name = "pay_book_number")
	private @Nullable Integer payBookNumber;

	@Column(name = "pay_book_hash")
	private @Nullable String payBookHash;

	@Convert(converter = ScopeItemsConverter.class)
	@Column(name = "inclusions", nullable = false)
	private List<ScopeItem> inclusions;

	@Convert(converter = ScopeItemsConverter.class)
	@Column(name = "exclusions", nullable = false)
	private List<ScopeItem> exclusions;

	@Convert(converter = PoliciesConverter.class)
	@Column(name = "policies", nullable = false)
	private List<PolicyRef> policies;

	@Enumerated(EnumType.STRING)
	@Column(name = "provider_arrangement", nullable = false, length = 30)
	private ProviderArrangementKind providerArrangement;

	@Column(name = "provider_id")
	private @Nullable UUID providerId;

	@Column(name = "message_to_customer", length = 1000)
	private @Nullable String messageToCustomer;

	@Column(name = "created_by_staff_id", nullable = false, updatable = false)
	private UUID createdByStaffId;

	@Column(name = "sent_at")
	private @Nullable Instant sentAt;

	@Column(name = "expires_at")
	private @Nullable Instant expiresAt;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "rejection_reason", length = 500)
	private @Nullable String rejectionReason;

	/**
	 * The staff note with the internal reason the version was withdrawn for: the text is kept on
	 * the request's erasable notes, not on the version (P1.A1a).
	 */
	@Column(name = "withdrawal_note_id")
	private @Nullable UUID withdrawalNoteId;

	@Column(name = "withdrawal_message", length = 500)
	private @Nullable String withdrawalMessage;

	@Column(name = "accepted_at")
	private @Nullable Instant acceptedAt;

	@Column(name = "agreement_id")
	private @Nullable UUID agreementId;

	@Column(name = "invoice_id")
	private @Nullable UUID invoiceId;

	/** For JPA. */
	protected OfferVersionEntity() {
		this.offerId = new UUID(0, 0);
		this.status = OfferStatus.DRAFT;
		this.agreementKind = AgreementKind.ONE_TIME_ORDER;
		this.serviceCode = "";
		this.variantCode = "";
		this.schedule = new ScheduleRule.OneTime(java.time.LocalDate.EPOCH, java.time.LocalTime.MIDNIGHT,
				java.time.Duration.ofMinutes(1));
		this.timeZone = ZoneId.of("UTC");
		this.formVersionId = new UUID(0, 0);
		this.answers = BookingJson.MAPPER.createObjectNode();
		this.conditions = Set.of();
		this.priceSnapshotId = new UUID(0, 0);
		this.inclusions = List.of();
		this.exclusions = List.of();
		this.policies = List.of();
		this.providerArrangement = ProviderArrangementKind.TO_BE_ASSIGNED;
		this.createdByStaffId = new UUID(0, 0);
	}

	/** A new draft version with its terms. */
	public OfferVersionEntity(UUID offerId, int number, String serviceCode, UUID createdByStaffId, Terms terms) {
		this.offerId = Objects.requireNonNull(offerId, "offerId");
		if (number < 1) {
			throw new IllegalArgumentException("Offer versions are numbered from 1");
		}
		this.number = number;
		this.status = OfferStatus.DRAFT;
		this.serviceCode = Objects.requireNonNull(serviceCode, "serviceCode");
		this.createdByStaffId = Objects.requireNonNull(createdByStaffId, "createdByStaffId");
		this.agreementKind = AgreementKind.ONE_TIME_ORDER;
		this.variantCode = "";
		this.schedule = terms.schedule();
		this.timeZone = terms.timeZone();
		this.formVersionId = terms.formVersionId();
		this.answers = terms.answers();
		this.conditions = Set.of();
		this.priceSnapshotId = terms.priceSnapshotId();
		this.inclusions = List.of();
		this.exclusions = List.of();
		this.policies = List.of();
		this.providerArrangement = ProviderArrangementKind.TO_BE_ASSIGNED;
		replaceTerms(terms);
	}

	/**
	 * A version's terms: everything the operator chose and the backend worked out for it.
	 *
	 * @param payBook the pay book version in force when it was priced: key, number and hash, or
	 * {@code null} if none was
	 */
	public record Terms(AgreementKind agreementKind, String variantCode, ScheduleRule schedule, ZoneId timeZone,
			int formNumber, UUID formVersionId, ObjectNode answers, Set<PriceCondition> conditions,
			UUID priceSnapshotId, @Nullable PayBookRef payBook, List<ScopeItem> inclusions, List<ScopeItem> exclusions,
			List<PolicyRef> policies, ProviderArrangement providerArrangement, @Nullable String messageToCustomer) {

		public Terms {
			Objects.requireNonNull(agreementKind, "agreementKind");
			Objects.requireNonNull(variantCode, "variantCode");
			Objects.requireNonNull(schedule, "schedule");
			Objects.requireNonNull(timeZone, "timeZone");
			Objects.requireNonNull(formVersionId, "formVersionId");
			answers = answers.deepCopy();
			conditions = Set.copyOf(conditions);
			Objects.requireNonNull(priceSnapshotId, "priceSnapshotId");
			inclusions = List.copyOf(inclusions);
			exclusions = List.copyOf(exclusions);
			policies = List.copyOf(policies);
			Objects.requireNonNull(providerArrangement, "providerArrangement");
		}

		@Override
		public ObjectNode answers() {
			return this.answers.deepCopy();
		}

		/** Without the answers, which can be personal data. */
		@Override
		public String toString() {
			return "Terms[agreementKind=" + this.agreementKind + ", variantCode=" + this.variantCode + "]";
		}

	}

	/** A pay book version: its key, number and content hash. */
	public record PayBookRef(String key, int number, String contentHash) {

	}

	/**
	 * Replaces a draft's terms.
	 * @throws IllegalStateException if the version is not a draft
	 */
	public void replaceTerms(Terms terms) {
		if (this.status != OfferStatus.DRAFT) {
			throw new IllegalStateException("Only a draft's terms can change");
		}
		this.agreementKind = terms.agreementKind();
		this.variantCode = terms.variantCode();
		this.schedule = terms.schedule();
		this.timeZone = terms.timeZone();
		this.formNumber = terms.formNumber();
		this.formVersionId = terms.formVersionId();
		this.answers = terms.answers();
		this.conditions = terms.conditions();
		this.priceSnapshotId = terms.priceSnapshotId();
		this.payBookKey = (terms.payBook() != null) ? terms.payBook().key() : null;
		this.payBookNumber = (terms.payBook() != null) ? terms.payBook().number() : null;
		this.payBookHash = (terms.payBook() != null) ? terms.payBook().contentHash() : null;
		this.inclusions = terms.inclusions();
		this.exclusions = terms.exclusions();
		this.policies = terms.policies();
		this.providerArrangement = terms.providerArrangement().kind();
		this.providerId = terms.providerArrangement().providerId();
		this.messageToCustomer = terms.messageToCustomer();
	}

	/** The version's terms, for a revision to copy. */
	public Terms terms() {
		return new Terms(this.agreementKind, this.variantCode, this.schedule, this.timeZone, this.formNumber,
				this.formVersionId, this.answers, this.conditions, this.priceSnapshotId,
				(this.payBookKey != null) ? new PayBookRef(this.payBookKey, Objects.requireNonNull(this.payBookNumber),
						Objects.requireNonNull(this.payBookHash)) : null,
				this.inclusions, this.exclusions, this.policies,
				new ProviderArrangement(this.providerArrangement, this.providerId), this.messageToCustomer);
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "The offer version is not saved yet");
	}

	/** Stores the status the transition table gave. */
	public void moveTo(OfferStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** Records the send, with the deadline to accept and pay. */
	public void sent(Instant at, Instant expiresAt) {
		this.sentAt = Objects.requireNonNull(at, "at");
		this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
	}

	/** Records when it was accepted, rejected, withdrawn, superseded or expired. */
	public void decided(Instant at) {
		this.decidedAt = Objects.requireNonNull(at, "at");
	}

	public void rejectedBecause(@Nullable String reason) {
		this.rejectionReason = reason;
	}

	/**
	 * Records why staff withdrew the version.
	 * @param noteId the staff note with the internal reason
	 * @param messageToCustomer what the customer is told, if the version was sent
	 */
	public void withdrawnBecause(UUID noteId, @Nullable String messageToCustomer) {
		this.withdrawalNoteId = Objects.requireNonNull(noteId, "noteId");
		this.withdrawalMessage = messageToCustomer;
	}

	/** Records the acceptance and what it created. */
	public void accepted(Instant at, UUID agreementId, UUID invoiceId) {
		this.acceptedAt = Objects.requireNonNull(at, "at");
		this.agreementId = Objects.requireNonNull(agreementId, "agreementId");
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
	}

	public UUID getOfferId() {
		return this.offerId;
	}

	public int getNumber() {
		return this.number;
	}

	public OfferStatus getStatus() {
		return this.status;
	}

	public AgreementKind getAgreementKind() {
		return this.agreementKind;
	}

	public String getServiceCode() {
		return this.serviceCode;
	}

	public String getVariantCode() {
		return this.variantCode;
	}

	public ScheduleRule getSchedule() {
		return this.schedule;
	}

	public ZoneId getTimeZone() {
		return this.timeZone;
	}

	public int getFormNumber() {
		return this.formNumber;
	}

	public UUID getFormVersionId() {
		return this.formVersionId;
	}

	public ObjectNode getAnswers() {
		return this.answers.deepCopy();
	}

	public Set<PriceCondition> getConditions() {
		return this.conditions;
	}

	public UUID getPriceSnapshotId() {
		return this.priceSnapshotId;
	}

	public List<ScopeItem> getInclusions() {
		return this.inclusions;
	}

	public List<ScopeItem> getExclusions() {
		return this.exclusions;
	}

	public List<PolicyRef> getPolicies() {
		return this.policies;
	}

	public ProviderArrangement getProviderArrangement() {
		return new ProviderArrangement(this.providerArrangement, this.providerId);
	}

	public @Nullable String getMessageToCustomer() {
		return this.messageToCustomer;
	}

	public UUID getCreatedByStaffId() {
		return this.createdByStaffId;
	}

	public @Nullable Instant getSentAt() {
		return this.sentAt;
	}

	public @Nullable Instant getExpiresAt() {
		return this.expiresAt;
	}

	public @Nullable Instant getDecidedAt() {
		return this.decidedAt;
	}

	public @Nullable String getRejectionReason() {
		return this.rejectionReason;
	}

	public @Nullable UUID getWithdrawalNoteId() {
		return this.withdrawalNoteId;
	}

	public @Nullable String getWithdrawalMessage() {
		return this.withdrawalMessage;
	}

	public @Nullable Instant getAcceptedAt() {
		return this.acceptedAt;
	}

	public @Nullable UUID getAgreementId() {
		return this.agreementId;
	}

	public @Nullable UUID getInvoiceId() {
		return this.invoiceId;
	}

	@Override
	public String toString() {
		return "OfferVersionEntity[offerId=" + this.offerId + ", number=" + this.number + ", status=" + this.status + "]";
	}

}
