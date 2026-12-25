package com.homeservice.api.billing.payment.web;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.AttemptProgressView;
import com.homeservice.api.billing.CheckoutAttemptView;
import com.homeservice.api.billing.CheckoutState;
import com.homeservice.api.billing.CheckoutView;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceKind;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.NotPayableReason;
import com.homeservice.api.billing.PaymentAttemptStatus;
import com.homeservice.api.billing.PaymentCustomerAction;
import com.homeservice.api.billing.PaymentFailureReason;
import com.homeservice.api.billing.PaymentIntentStatus;
import com.homeservice.api.billing.PaymentLinkCheckoutView;
import com.homeservice.api.billing.PaymentMethodGroup;
import com.homeservice.api.billing.PaymentMethodView;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The response records of the checkout, payment-method and payment-link endpoints, one per contract
 * schema ({@code billing.yaml}). Enum fields are enums with the contract's values; fields that may
 * be absent are left out when they have no value. No record holds a payer, a recipient, an address
 * or a phone number (only its masked form, for the channel that started the attempt).
 */
final class CheckoutResponses {

	private CheckoutResponses() {
	}

	/**
	 * Contract schema {@code PaymentStatus}: a payment attempt's status as clients see it. Main's
	 * {@code PENDING} is the design's {@code AWAITING_CUSTOMER_ACTION}; the other values come with
	 * the follow-ups of P1.D1 (contract billing.yaml, "THE PAYMENT STATUS") and P1.D4.
	 */
	enum PaymentStatus {

		CREATED, AWAITING_CUSTOMER_ACTION, PROCESSING, VERIFICATION_PENDING, SUCCEEDED, FAILED, EXPIRED, CANCELLED,
		DUPLICATE, PARTIALLY_REFUNDED, REFUNDED, DISPUTED, CHARGED_BACK;

		static PaymentStatus of(PaymentAttemptStatus status) {
			return switch (status) {
				case CREATED -> CREATED;
				case PENDING -> AWAITING_CUSTOMER_ACTION;
				case SUCCEEDED -> SUCCEEDED;
				case FAILED -> FAILED;
				case EXPIRED -> EXPIRED;
				case DUPLICATE -> DUPLICATE;
			};
		}

	}

	/** Contract schema {@code CheckoutStatus}: a payment intent's status as customers see it. */
	enum CheckoutStatus {

		OPEN, PAID, EXPIRED, CANCELLED;

		static CheckoutStatus of(PaymentIntentStatus status) {
			return switch (status) {
				case OPEN -> OPEN;
				case EXPIRED -> EXPIRED;
				case PAID, ALLOCATED, ALLOCATION_REFUSED -> PAID;
				case CANCELLED -> CANCELLED;
			};
		}

	}

	/** Contract schema {@code CatalogueName}. */
	record NameResponse(String language, String name) {

	}

	/** Contract schema {@code PaymentMethod}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PaymentMethodResponse(String code, PaymentMethodGroup group, List<NameResponse> names, @Nullable URI iconUrl,
			PaymentCustomerAction customerAction, boolean requiresPhoneNumber,
			@Nullable Long customerActionTimeoutSeconds, @Nullable MoneyAmount minimumAmount,
			@Nullable MoneyAmount maximumAmount) {

		static PaymentMethodResponse from(PaymentMethodView method, CurrencyDefinitions currencies) {
			return new PaymentMethodResponse(method.code(), method.group(),
					method.names().stream().map(name -> new NameResponse(name.language(), name.name())).toList(),
					method.iconUrl(), method.customerAction(), method.requiresPhoneNumber(),
					(method.customerActionTimeout() != null) ? method.customerActionTimeout().toSeconds() : null,
					amount(method.minimumAmount(), currencies), amount(method.maximumAmount(), currencies));
		}

	}

	/** Contract schema {@code PaymentMethodList}. */
	record PaymentMethodListResponse(List<PaymentMethodResponse> items) {

	}

	/** Contract schema {@code CheckoutInvoiceLine}: no internal reference. */
	record CheckoutInvoiceLineResponse(int lineNumber, InvoiceItem item, int quantity, MoneyAmount unitAmount,
			MoneyAmount amount) {

	}

	/** Contract schema {@code CheckoutInvoice}: without its payer, agreement, credit notes or payments. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CheckoutInvoiceResponse(UUID id, @Nullable String number, InvoiceKind kind, InvoiceStatus status,
			MoneyAmount total, MoneyAmount balance, @Nullable Instant dueAt, List<CheckoutInvoiceLineResponse> lines) {

	}

	/** Contract schema {@code CheckoutIntent}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CheckoutIntentResponse(UUID id, CheckoutStatus status, MoneyAmount amount, Instant expiresAt,
			@Nullable Instant paidAt) {

	}

	/** Contract schema {@code CustomerPaymentAttempt}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerPaymentAttemptResponse(UUID id, PaymentStatus status, String method,
			PaymentCustomerAction customerAction, MoneyAmount amount, @Nullable URI checkoutUrl,
			@Nullable String phoneNumberMasked, @Nullable Instant customerActionExpiresAt,
			@Nullable PaymentFailureReason failureReason, Instant createdAt, @Nullable Instant confirmedAt) {

		static CustomerPaymentAttemptResponse from(CheckoutAttemptView attempt, CurrencyDefinitions currencies) {
			return new CustomerPaymentAttemptResponse(attempt.id(), PaymentStatus.of(attempt.status()), attempt.method(),
					attempt.customerAction(), MoneyAmount.of(attempt.amount(), currencies.require(attempt.amount().currency())),
					attempt.checkoutUrl(), attempt.phoneNumberMasked(), attempt.customerActionExpiresAt(),
					attempt.failureReason(), attempt.createdAt(), attempt.confirmedAt());
		}

		@Override
		public String toString() {
			return "CustomerPaymentAttemptResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** Contract schema {@code Checkout}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CheckoutResponse(String marketCode, CheckoutInvoiceResponse invoice, CheckoutState state,
			@Nullable NotPayableReason notPayableReason, @Nullable MoneyAmount amountToPay,
			@Nullable CheckoutIntentResponse intent, List<CustomerPaymentAttemptResponse> attempts,
			List<PaymentMethodResponse> methods, @Nullable Boolean earlierPaymentUnderReview,
			@Nullable Boolean earlierPaymentReversed, @Nullable Long pollAfterSeconds) {

		static CheckoutResponse from(CheckoutView checkout, CurrencyDefinitions currencies) {
			var invoice = checkout.invoice();
			var currency = currencies.require(invoice.currency());
			var intent = checkout.intent();
			return new CheckoutResponse(checkout.marketCode(),
					new CheckoutInvoiceResponse(invoice.id(), invoice.number(), invoice.kind(), invoice.status(),
							MoneyAmount.of(invoice.total(), currency), MoneyAmount.of(invoice.balance(), currency),
							invoice.dueAt(),
							invoice.lines()
								.stream()
								.map(line -> new CheckoutInvoiceLineResponse(line.lineNumber(), line.item(), line.quantity(),
										MoneyAmount.of(line.unitAmount(), currency), MoneyAmount.of(line.amount(), currency)))
								.toList()),
					checkout.state(), checkout.notPayableReason(), amount(checkout.amountToPay(), currencies),
					(intent != null) ? new CheckoutIntentResponse(intent.id(), CheckoutStatus.of(intent.status()),
							MoneyAmount.of(intent.amount(), currencies.require(intent.amount().currency())),
							intent.expiresAt(), intent.paidAt()) : null,
					checkout.attempts().stream().map(attempt -> CustomerPaymentAttemptResponse.from(attempt, currencies)).toList(),
					checkout.methods().stream().map(method -> PaymentMethodResponse.from(method, currencies)).toList(),
					checkout.earlierPaymentUnderReview(), checkout.earlierPaymentReversed(), seconds(checkout.pollAfter()));
		}

	}

	/** The {@code link} of contract schema {@code PaymentLinkCheckout}. */
	record PaymentLinkResponse(Instant expiresAt) {

	}

	/** Contract schema {@code PaymentLinkCheckout}: no personal data. */
	record PaymentLinkCheckoutResponse(PaymentLinkResponse link, CheckoutResponse checkout) {

		static PaymentLinkCheckoutResponse from(PaymentLinkCheckoutView view, CurrencyDefinitions currencies) {
			return new PaymentLinkCheckoutResponse(new PaymentLinkResponse(view.expiresAt()),
					CheckoutResponse.from(view.checkout(), currencies));
		}

	}

	/** Contract schema {@code PaymentAttemptProgress}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PaymentAttemptProgressResponse(CustomerPaymentAttemptResponse attempt, CheckoutState checkoutState,
			@Nullable Long pollAfterSeconds) {

		static PaymentAttemptProgressResponse from(AttemptProgressView progress, CurrencyDefinitions currencies) {
			return new PaymentAttemptProgressResponse(CustomerPaymentAttemptResponse.from(progress.attempt(), currencies),
					progress.checkoutState(), seconds(progress.pollAfter()));
		}

	}

	private static @Nullable MoneyAmount amount(@Nullable Money money, CurrencyDefinitions currencies) {
		return (money != null) ? MoneyAmount.of(money, currencies.require(money.currency())) : null;
	}

	private static @Nullable Long seconds(@Nullable Duration duration) {
		return (duration != null) ? Math.max(1, duration.toSeconds()) : null;
	}

}
