package com.homeservice.api.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * An agreement's billing schedule (Design §4.3): what generates its invoices.
 *
 * @param id the schedule's ID
 * @param agreementId the agreement
 * @param cadence one invoice, one per cycle or one per month
 * @param cycleDays the cycle length in days, for {@link BillingCadence#CYCLE}
 * @param anchorDate the local date period 0 starts on
 * @param timeZone the IANA time zone of the service location
 * @param unitPrice the agreed price: of one occurrence, or of one month for a placement
 * @param nextPeriod the next period to invoice
 * @param nextIssueAt when it is invoiced; {@code null} once the schedule ended
 * @param endedAt when the schedule stopped invoicing, if it did
 */
public record BillingScheduleView(UUID id, UUID agreementId, BillingCadence cadence, @Nullable Integer cycleDays,
		LocalDate anchorDate, ZoneId timeZone, Money unitPrice, int nextPeriod, @Nullable Instant nextIssueAt,
		@Nullable Instant endedAt) {

}
