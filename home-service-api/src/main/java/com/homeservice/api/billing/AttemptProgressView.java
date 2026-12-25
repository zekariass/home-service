package com.homeservice.api.billing;

import java.time.Duration;

import org.jspecify.annotations.Nullable;

/**
 * An attempt and the state of its checkout (contract {@code PaymentAttemptProgress}).
 * @param pollAfter while the attempt is not final: when to poll again
 */
public record AttemptProgressView(CheckoutAttemptView attempt, CheckoutState checkoutState,
		@Nullable Duration pollAfter) {

}
