/**
 * Internal: the billing module's HTTP API, {@code contracts/openapi/modules/billing.yaml}. Staff
 * read invoices with their lines, credit notes and payments, in the market of the {@code X-Market}
 * header, with the {@code billing.view-invoices} permission. Only the controllers use the
 * response records; money goes out as {@code MoneyAmount}.
 */
@NullMarked
package com.homeservice.api.billing.web;

import org.jspecify.annotations.NullMarked;
