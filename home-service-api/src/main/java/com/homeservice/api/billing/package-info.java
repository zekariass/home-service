/**
 * <b>Billing and payments</b> module.
 * <p>
 * Billing schedules, invoices and credit notes, payment intents and attempts, gateway
 * adapters, routing, webhooks, verification, refunds, recurring collection, payment links and
 * reconciliation (Design §15.2, §10).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Billing and payments")
package com.homeservice.api.billing;

import org.springframework.modulith.ApplicationModule;
