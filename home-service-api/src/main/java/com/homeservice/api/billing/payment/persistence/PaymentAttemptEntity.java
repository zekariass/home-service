package com.homeservice.api.billing.payment.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.PaymentAttemptStatus;
import com.homeservice.api.billing.PaymentCustomerAction;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One try at paying an intent through one gateway (Design §10.1 step 3). Its ID is the merchant
 * reference and the gateway idempotency key. The status changes only through the attempt's
 * transition table; the database lets at most one attempt of an intent be {@code SUCCEEDED}.
 */
@Entity
@Table(name = "payment_attempts")
@DynamicUpdate
public class PaymentAttemptEntity extends MarketScopedEntity {

	@Column(name = "intent_id", nullable = false, updatable = false)
	private UUID intentId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private PaymentAttemptStatus status;

	@Column(name = "method", nullable = false, length = 40, updatable = false)
	private String method;

	@Column(name = "gateway", nullable = false, length = 40, updatable = false)
	private String gateway;

	@Column(name = "idempotency_key", nullable = false, length = 100, updatable = false)
	private String idempotencyKey;

	@Column(name = "gateway_transaction_id", length = 100)
	private @Nullable String gatewayTransactionId;

	@Column(name = "checkout_url", length = 2000)
	private @Nullable String checkoutUrl;

	@Column(name = "failure_code", length = 60)
	private @Nullable String failureCode;

	@Column(name = "confirmed_at")
	private @Nullable Instant confirmedAt;

	@Column(name = "reported_amount")
	private @Nullable BigDecimal reportedAmount;

	@Column(name = "reported_currency", length = 3)
	private @Nullable String reportedCurrency;

	@Column(name = "amount_mismatch_at")
	private @Nullable Instant amountMismatchAt;

	@Column(name = "payment_link_id", updatable = false)
	private @Nullable UUID paymentLinkId;

	@Enumerated(EnumType.STRING)
	@Column(name = "customer_action", nullable = false, length = 20, updatable = false)
	private PaymentCustomerAction customerAction;

	@Column(name = "customer_action_expires_at", updatable = false)
	private @Nullable Instant customerActionExpiresAt;

	@Column(name = "phone_number_masked", length = 20, updatable = false)
	private @Nullable String phoneNumberMasked;

	@Column(name = "phone_number_pseudonym", updatable = false)
	private byte @Nullable [] phoneNumberPseudonym;

	/** For JPA. */
	protected PaymentAttemptEntity() {
		this.intentId = new UUID(0, 0);
		this.status = PaymentAttemptStatus.CREATED;
		this.method = "";
		this.gateway = "";
		this.idempotencyKey = "";
		this.customerAction = PaymentCustomerAction.REDIRECT;
	}

	/** An attempt started through billing's Java API, without a payment link or a phone number. */
	public PaymentAttemptEntity(UUID intentId, String method, String gateway, String idempotencyKey,
			PaymentCustomerAction customerAction) {
		this(intentId, method, gateway, idempotencyKey, customerAction, null, null, null, null);
	}

	/**
	 * An attempt started at a checkout.
	 * @param paymentLinkId the link it is started through, if any
	 * @param customerActionExpiresAt the end of the customer's countdown, for a prompt
	 * @param phoneNumberMasked the prompted number, all but its last two digits masked
	 * @param phoneNumberPseudonym the number's keyed HMAC, never the number
	 */
	public PaymentAttemptEntity(UUID intentId, String method, String gateway, String idempotencyKey,
			PaymentCustomerAction customerAction, @Nullable UUID paymentLinkId, @Nullable Instant customerActionExpiresAt,
			@Nullable String phoneNumberMasked, byte @Nullable [] phoneNumberPseudonym) {
		this.intentId = Objects.requireNonNull(intentId, "intentId");
		this.method = Objects.requireNonNull(method, "method");
		this.gateway = Objects.requireNonNull(gateway, "gateway");
		this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
		this.customerAction = Objects.requireNonNull(customerAction, "customerAction");
		if ((phoneNumberMasked == null) != (phoneNumberPseudonym == null)) {
			throw new IllegalArgumentException("A masked phone number comes with its pseudonym");
		}
		this.paymentLinkId = paymentLinkId;
		this.customerActionExpiresAt = customerActionExpiresAt;
		this.phoneNumberMasked = phoneNumberMasked;
		this.phoneNumberPseudonym = (phoneNumberPseudonym != null) ? phoneNumberPseudonym.clone() : null;
		this.status = PaymentAttemptStatus.CREATED;
	}

	/** Stores the result of a transition of the attempt table. */
	public void moveTo(PaymentAttemptStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** What the gateway said when it started the payment. */
	public void recordCheckout(@Nullable String gatewayTransactionId, @Nullable String checkoutUrl) {
		recordGatewayTransaction(gatewayTransactionId);
		this.checkoutUrl = checkoutUrl;
	}

	/**
	 * The gateway's ID for the payment, when it first tells it. A later, different ID is not stored.
	 * @return false if the gateway reported a different ID than the one stored (for the caller to log)
	 */
	public boolean recordGatewayTransaction(@Nullable String gatewayTransactionId) {
		if (gatewayTransactionId == null) {
			return true;
		}
		String reported = truncate(gatewayTransactionId, 100);
		if (this.gatewayTransactionId == null) {
			this.gatewayTransactionId = reported;
			return true;
		}
		return this.gatewayTransactionId.equals(reported);
	}

	/**
	 * The gateway reported a success for another amount or currency than the intent's (Design §10.10):
	 * the report as received, for reconciliation. Not money the platform charges, so it is stored as
	 * reported, unrounded.
	 * @param amount the reported amount, or null if the gateway reported none
	 * @param currency the reported currency code, with the amount
	 * @return whether this is new: the first mismatch, or a different report than the stored one
	 */
	public boolean recordAmountMismatch(@Nullable BigDecimal amount, @Nullable String currency, Instant at) {
		if ((amount == null) != (currency == null)) {
			throw new IllegalArgumentException("A reported amount has a currency");
		}
		String code = (currency != null) ? truncate(currency, 3) : null;
		boolean same = this.amountMismatchAt != null && Objects.equals(code, this.reportedCurrency)
				&& ((amount == null) ? this.reportedAmount == null
						: this.reportedAmount != null && this.reportedAmount.compareTo(amount) == 0);
		if (same) {
			return false;
		}
		this.reportedAmount = amount;
		this.reportedCurrency = code;
		this.amountMismatchAt = Objects.requireNonNull(at, "at");
		return true;
	}

	/** The gateway's reason code for a refusal or failure. */
	public void recordFailure(@Nullable String failureCode) {
		this.failureCode = (failureCode != null) ? truncate(failureCode, 60) : null;
	}

	/** When the gateway's confirmed success was recorded. */
	public void recordConfirmation(Instant confirmedAt) {
		this.confirmedAt = Objects.requireNonNull(confirmedAt, "confirmedAt");
	}

	private static String truncate(String value, int length) {
		return (value.length() <= length) ? value : value.substring(0, length);
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getIntentId() {
		return this.intentId;
	}

	public PaymentAttemptStatus getStatus() {
		return this.status;
	}

	public String getMethod() {
		return this.method;
	}

	public String getGateway() {
		return this.gateway;
	}

	public String getIdempotencyKey() {
		return this.idempotencyKey;
	}

	public @Nullable String getGatewayTransactionId() {
		return this.gatewayTransactionId;
	}

	public @Nullable String getCheckoutUrl() {
		return this.checkoutUrl;
	}

	public @Nullable String getFailureCode() {
		return this.failureCode;
	}

	public @Nullable Instant getConfirmedAt() {
		return this.confirmedAt;
	}

	public @Nullable BigDecimal getReportedAmount() {
		return this.reportedAmount;
	}

	public @Nullable String getReportedCurrency() {
		return this.reportedCurrency;
	}

	public @Nullable Instant getAmountMismatchAt() {
		return this.amountMismatchAt;
	}

	public @Nullable UUID getPaymentLinkId() {
		return this.paymentLinkId;
	}

	public PaymentCustomerAction getCustomerAction() {
		return this.customerAction;
	}

	public @Nullable Instant getCustomerActionExpiresAt() {
		return this.customerActionExpiresAt;
	}

	public @Nullable String getPhoneNumberMasked() {
		return this.phoneNumberMasked;
	}

	public byte @Nullable [] getPhoneNumberPseudonym() {
		return (this.phoneNumberPseudonym != null) ? this.phoneNumberPseudonym.clone() : null;
	}

}
