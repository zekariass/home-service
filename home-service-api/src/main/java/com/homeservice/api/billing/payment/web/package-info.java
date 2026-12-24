/**
 * Internal: the public endpoint where payment gateways send their webhooks
 * ({@code contracts/openapi/modules/billing.yaml}). It verifies each request through the gateway's
 * adapter and stores it in the webhook inbox.
 */
@NullMarked
package com.homeservice.api.billing.payment.web;

import org.jspecify.annotations.NullMarked;
