package com.homeservice.api.booking.persistence;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.booking.Recipient;
import com.homeservice.api.booking.RequestSource;
import com.homeservice.api.booking.RequestStatus;
import com.homeservice.api.booking.SlaKind;
import com.homeservice.api.catalogue.ServiceModel;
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
 * A customer's service request (Design §6.2, §15.7): a row of {@code service_requests}. Its status
 * changes only through booking's request transition table, with {@link #moveTo}. The answers,
 * address, recipient and notes are personal data; {@link #toString} leaves them out.
 */
@Entity
@Table(name = "service_requests")
public class RequestEntity extends MarketScopedEntity {

	@Column(name = "reference", nullable = false, updatable = false, length = 16)
	private String reference;

	@Column(name = "customer_id", nullable = false, updatable = false)
	private UUID customerId;

	@Column(name = "created_by_staff_id", updatable = false)
	private @Nullable UUID createdByStaffId;

	@Enumerated(EnumType.STRING)
	@Column(name = "source", nullable = false, updatable = false, length = 20)
	private RequestSource source;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 30)
	private RequestStatus status;

	@Column(name = "service_code", nullable = false, updatable = false, length = 60)
	private String serviceCode;

	@Column(name = "variant_code", length = 60)
	private @Nullable String variantCode;

	@Enumerated(EnumType.STRING)
	@Column(name = "model", length = 20)
	private @Nullable ServiceModel model;

	@Column(name = "form_number")
	private @Nullable Integer formNumber;

	@Column(name = "form_version_id")
	private @Nullable UUID formVersionId;

	@Convert(converter = AnswersConverter.class)
	@Column(name = "answers")
	private @Nullable ObjectNode answers;

	@Convert(converter = AddressConverter.class)
	@Column(name = "service_address")
	private @Nullable Map<String, String> serviceAddress;

	@Column(name = "zone_id")
	private @Nullable UUID zoneId;

	@Convert(converter = ScheduleConverter.class)
	@Column(name = "preferred_schedule")
	private @Nullable ScheduleRule preferredSchedule;

	@Convert(converter = RecipientConverter.class)
	@Column(name = "recipient")
	private @Nullable Recipient recipient;

	@Column(name = "customer_notes", length = 1000)
	private @Nullable String customerNotes;

	@Column(name = "clarification_message", length = 1000)
	private @Nullable String clarificationMessage;

	@Column(name = "clarification_requested_at")
	private @Nullable Instant clarificationRequestedAt;

	@Column(name = "clarification_response", length = 2000)
	private @Nullable String clarificationResponse;

	@Column(name = "clarification_responded_at")
	private @Nullable Instant clarificationRespondedAt;

	@Column(name = "submitted_at")
	private @Nullable Instant submittedAt;

	@Column(name = "offer_expected_by")
	private @Nullable Instant offerExpectedBy;

	@Enumerated(EnumType.STRING)
	@Column(name = "sla_kind", length = 20)
	private @Nullable SlaKind slaKind;

	@Column(name = "sla_due_at")
	private @Nullable Instant slaDueAt;

	/** The customer's own reason for withdrawing it, kept here (not in the history) so it can be erased. */
	@Column(name = "withdrawal_reason", length = 500)
	private @Nullable String withdrawalReason;

	/** For JPA. */
	protected RequestEntity() {
		this.reference = "";
		this.customerId = new UUID(0, 0);
		this.source = RequestSource.SELF_SERVICE;
		this.status = RequestStatus.DRAFT;
		this.serviceCode = "";
	}

	/**
	 * A new draft request.
	 * @param createdByStaffId the operator who records it for the customer, or {@code null} for
	 * self-service
	 */
	public RequestEntity(String reference, UUID customerId, @Nullable UUID createdByStaffId, RequestSource source,
			String serviceCode) {
		this.reference = Objects.requireNonNull(reference, "reference");
		this.customerId = Objects.requireNonNull(customerId, "customerId");
		this.createdByStaffId = createdByStaffId;
		this.source = Objects.requireNonNull(source, "source");
		if ((createdByStaffId == null) != (source == RequestSource.SELF_SERVICE)) {
			throw new IllegalArgumentException("Only an operator records an assisted request, and only for one");
		}
		this.status = RequestStatus.DRAFT;
		this.serviceCode = Objects.requireNonNull(serviceCode, "serviceCode");
	}

	/** The ID, once saved. */
	public UUID id() {
		return Objects.requireNonNull(getId(), "The request is not saved yet");
	}

	/** Stores the status the transition table gave. */
	public void moveTo(RequestStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	public void chooseVariant(@Nullable String variantCode) {
		this.variantCode = variantCode;
	}

	public void chooseModel(@Nullable ServiceModel model) {
		this.model = model;
	}

	/** Stores answers with the published form version they were given to. */
	public void answer(int formNumber, UUID formVersionId, ObjectNode answers) {
		this.formNumber = formNumber;
		this.formVersionId = Objects.requireNonNull(formVersionId, "formVersionId");
		this.answers = answers.deepCopy();
	}

	/** Changes the service address; the zone is resolved again at submission. */
	public void locate(Map<String, String> address) {
		this.serviceAddress = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(address, "address")));
		this.zoneId = null;
	}

	/** Stores the coverage zone the backend resolved for the address. */
	public void resolveZone(@Nullable UUID zoneId) {
		this.zoneId = zoneId;
	}

	public void prefer(@Nullable ScheduleRule schedule) {
		this.preferredSchedule = schedule;
	}

	public void receiveBy(@Nullable Recipient recipient) {
		this.recipient = recipient;
	}

	public void note(@Nullable String customerNotes) {
		this.customerNotes = customerNotes;
	}

	/** Records the submission time and the time the customer can expect an offer by. */
	public void submitted(Instant submittedAt, Instant offerExpectedBy) {
		this.submittedAt = Objects.requireNonNull(submittedAt, "submittedAt");
		this.offerExpectedBy = Objects.requireNonNull(offerExpectedBy, "offerExpectedBy");
	}

	/** A new time the customer can expect an offer by, when the review starts again. */
	/** Keeps the customer's own reason for withdrawing it, if they gave one. */
	public void withdrawnBecause(@Nullable String reason) {
		this.withdrawalReason = reason;
	}

	public @Nullable String getWithdrawalReason() {
		return this.withdrawalReason;
	}

	public void expectOfferBy(Instant offerExpectedBy) {
		this.offerExpectedBy = Objects.requireNonNull(offerExpectedBy, "offerExpectedBy");
	}

	/** The SLA target that applies now, or none. */
	public void sla(@Nullable SlaKind kind, @Nullable Instant dueAt) {
		if ((kind == null) != (dueAt == null)) {
			throw new IllegalArgumentException("An SLA has a kind and a due time");
		}
		this.slaKind = kind;
		this.slaDueAt = dueAt;
	}

	/** The operator's clarification question; any earlier reply is cleared. */
	public void askForClarification(String message, Instant at) {
		this.clarificationMessage = Objects.requireNonNull(message, "message");
		this.clarificationRequestedAt = Objects.requireNonNull(at, "at");
		this.clarificationResponse = null;
		this.clarificationRespondedAt = null;
	}

	public void clarify(String response, Instant at) {
		this.clarificationResponse = Objects.requireNonNull(response, "response");
		this.clarificationRespondedAt = Objects.requireNonNull(at, "at");
	}

	public String getReference() {
		return this.reference;
	}

	public UUID getCustomerId() {
		return this.customerId;
	}

	public @Nullable UUID getCreatedByStaffId() {
		return this.createdByStaffId;
	}

	public RequestSource getSource() {
		return this.source;
	}

	public RequestStatus getStatus() {
		return this.status;
	}

	public String getServiceCode() {
		return this.serviceCode;
	}

	public @Nullable String getVariantCode() {
		return this.variantCode;
	}

	public @Nullable ServiceModel getModel() {
		return this.model;
	}

	public @Nullable Integer getFormNumber() {
		return this.formNumber;
	}

	public @Nullable UUID getFormVersionId() {
		return this.formVersionId;
	}

	/** A copy of the answers, or {@code null}. */
	public @Nullable ObjectNode getAnswers() {
		return (this.answers != null) ? this.answers.deepCopy() : null;
	}

	public @Nullable Map<String, String> getServiceAddress() {
		return this.serviceAddress;
	}

	public @Nullable UUID getZoneId() {
		return this.zoneId;
	}

	public @Nullable ScheduleRule getPreferredSchedule() {
		return this.preferredSchedule;
	}

	public @Nullable Recipient getRecipient() {
		return this.recipient;
	}

	public @Nullable String getCustomerNotes() {
		return this.customerNotes;
	}

	public @Nullable String getClarificationMessage() {
		return this.clarificationMessage;
	}

	public @Nullable Instant getClarificationRequestedAt() {
		return this.clarificationRequestedAt;
	}

	public @Nullable String getClarificationResponse() {
		return this.clarificationResponse;
	}

	public @Nullable Instant getClarificationRespondedAt() {
		return this.clarificationRespondedAt;
	}

	public @Nullable Instant getSubmittedAt() {
		return this.submittedAt;
	}

	public @Nullable Instant getOfferExpectedBy() {
		return this.offerExpectedBy;
	}

	public @Nullable SlaKind getSlaKind() {
		return this.slaKind;
	}

	public @Nullable Instant getSlaDueAt() {
		return this.slaDueAt;
	}

	/** Without the personal data. */
	@Override
	public String toString() {
		return "RequestEntity[id=" + getId() + ", reference=" + this.reference + ", status=" + this.status + "]";
	}

}
