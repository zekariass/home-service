/**
 * Internal: the JPA entities and Spring Data repositories of payments (payment intents, the
 * invoices they pay, and payment attempts). Only the billing module uses them; other modules go
 * through {@link com.homeservice.api.billing.PaymentService}. Every entity is market-scoped.
 * Lock order: an intent before its attempts, so two transactions never deadlock.
 */
@NullMarked
package com.homeservice.api.billing.payment.persistence;

import org.jspecify.annotations.NullMarked;
