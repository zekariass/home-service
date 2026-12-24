package com.homeservice.api.billing.payment.gateway;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * The gateway's server-side answer about one payment.
 *
 * @param status its state
 * @param amount what the gateway collected or is collecting, if it says; a success is accepted only
 * when it equals the intent's amount
 * @param gatewayTransactionId the gateway's ID for it, if it says
 * @param failureCode the gateway's short reason code for a failure, never personal data
 */
public record GatewayVerification(GatewayPaymentStatus status, @Nullable Money amount,
		@Nullable String gatewayTransactionId, @Nullable String failureCode) {

	public GatewayVerification {
		Objects.requireNonNull(status, "status");
	}

	/** Without the amount. */
	@Override
	public String toString() {
		return "GatewayVerification[status=" + status + ", gatewayTransactionId=" + gatewayTransactionId
				+ ", failureCode=" + failureCode + "]";
	}

}
