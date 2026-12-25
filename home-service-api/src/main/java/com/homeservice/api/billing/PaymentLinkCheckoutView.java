package com.homeservice.api.billing;

import java.time.Instant;

/**
 * What a payment link opens (contract {@code PaymentLinkCheckout}): when it expires, and its
 * invoice's checkout without personal data.
 */
public record PaymentLinkCheckoutView(Instant expiresAt, CheckoutView checkout) {

}
