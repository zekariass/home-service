/**
 * The gateway-neutral payment layer (Design §10.2): the {@link
 * com.homeservice.api.billing.payment.gateway.PaymentGateway} adapter interface and the records it
 * exchanges. Internal to the billing module; adapters live in sub-packages ({@code fake}, and
 * {@code chapa} in P1.D2).
 */
@NullMarked
package com.homeservice.api.billing.payment.gateway;

import org.jspecify.annotations.NullMarked;
