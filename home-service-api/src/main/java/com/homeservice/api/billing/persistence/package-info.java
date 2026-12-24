/**
 * Internal: the billing module's JPA entities and Spring Data repositories (billing schedules,
 * invoices and their lines, credit notes, payment allocations and document number series). Only
 * the billing module uses them; other modules go through
 * {@link com.homeservice.api.billing.BillingService} and
 * {@link com.homeservice.api.billing.InvoiceService}.
 * <p>
 * Every entity is market-scoped. Agreements, occurrences, price snapshots and payments belong to
 * other modules and are referenced by ID only. Issued invoices, their lines, credit notes and
 * payment allocations are never changed except where the database allows it (the invoice's status
 * and running totals); the triggers of the billing migration enforce that. Local dates are mapped
 * with the driver's {@code java.time} binding, so they do not depend on the JVM's time zone.
 */
@NullMarked
package com.homeservice.api.billing.persistence;

import org.jspecify.annotations.NullMarked;
