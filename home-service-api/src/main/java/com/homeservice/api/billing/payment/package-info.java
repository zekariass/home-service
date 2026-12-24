/**
 * Internal: the billing module's payment plumbing (Plan P0.28): configuration, gateway routing, and
 * the verification trigger. The payment core's published API is
 * {@link com.homeservice.api.billing.PaymentService} in the base package; the adapter interface is
 * in {@code payment.gateway}, the entities in {@code payment.persistence} and the webhook endpoint
 * in {@code payment.web}.
 */
@NullMarked
package com.homeservice.api.billing.payment;

import org.jspecify.annotations.NullMarked;
