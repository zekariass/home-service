/**
 * Agreements (Design §4.3, §15.7): one-time orders, recurring plans and placements, their
 * schedules, the occurrences the schedules generate, and change requests. Published to every
 * module as the {@code agreement} named interface of the scheduling module.
 * <p>
 * <b>For the booking module</b>: accepting an offer creates the agreement with
 * {@link com.homeservice.api.scheduling.agreement.AgreementService#createFromAcceptedOffer}, never
 * by writing this module's tables (AGENTS.md section 6). The call is idempotent per offer.
 * <p>
 * <b>For the fulfilment module</b>: the visit-day steps of an occurrence (en route, check-in, start,
 * completion, missed, a rejected check-in) go through
 * {@link com.homeservice.api.scheduling.agreement.OccurrenceVisitDay#apply} inside fulfilment's
 * transaction, with the facts fulfilment checked ({@link com.homeservice.api.scheduling.agreement.VisitDayFacts});
 * fulfilment keeps the visit's evidence, scheduling the occurrence's status and its history.
 * <p>
 * <b>Model.</b>
 * <ul>
 * <li>An <b>agreement</b> holds the accepted offer, the parties, the agreed price (until the
 * pricing engine's snapshots exist, P0.23), one policy version per kind (P0.22), the service
 * location's IANA time zone and its holiday rule, and its <b>service-location snapshot</b>
 * (Plan P1.SL): the map pin, coverage zone and address the offer was accepted with
 * ({@link com.homeservice.api.scheduling.agreement.NewServiceLocation}), immutable, read with
 * {@code AgreementService.serviceLocation} as a
 * {@link com.homeservice.api.scheduling.agreement.ServiceLocationView}. It is personal data, kept
 * out of {@code AgreementView}, events and logs. Next to it, its <b>job-details snapshot</b>
 * (Plan P1.SL2), as immutable: the service and variant codes booking passes
 * ({@link com.homeservice.api.scheduling.agreement.NewJobDetails}) with the service's risk tier
 * from the catalogue, read with {@code AgreementService.agreedService} as an
 * {@link com.homeservice.api.scheduling.agreement.AgreedServiceView}; and the recipient's first
 * name and the customer's notes, personal data read apart with {@code AgreementService.jobCard} as
 * a {@link com.homeservice.api.scheduling.agreement.JobCardView}.</li>
 * <li>A <b>schedule</b> is a small explicit rule ({@link com.homeservice.api.scheduling.agreement.ScheduleRule}):
 * one visit, or the same weekdays at the same local time every N weeks, with an elapsed
 * duration. Schedules are versioned: a scope change proposes the next version, and applying it
 * ends the current one where the new one takes over.</li>
 * <li>An <b>occurrence</b> stores its start and end instants (UTC) with the zone, and the local
 * schedule slot it was generated for, which makes generation idempotent. The time range is
 * indexed for the assignment module's overlap checks.</li>
 * <li>A <b>change request</b> is a record of its own with a kind, a status and its kind's
 * details, evaluated with the agreement's policy when it is requested.</li>
 * </ul>
 * The agreement, occurrence and change-request lifecycles are P0.11 transition tables
 * ({@code AgreementLifecycle}, {@code OccurrenceLifecycle}, {@code ChangeRequestLifecycle}), and
 * every status change writes the status history. Changes reach other modules as events through
 * the P0.10 outbox; the rolling horizon, pauses and request expiry are P0.10 timers.
 * <p>
 * <b>Rolling generation and locking.</b> Occurrences exist up to a horizon ahead of now
 * ({@code home-service.scheduling.horizon}), moved on by a timer. An occurrence is locked when it
 * is no longer scheduled, starts within the lock window ({@code home-service.scheduling.lock-window})
 * or has a {@link com.homeservice.api.scheduling.agreement.LockReason} (assigned, notified,
 * invoiced). A plan change takes effect only after the lock window and regenerates only unlocked
 * future occurrences; locked ones are left alone and reported for operations.
 * <p>
 * <b>Unpaid cycles.</b> When a recurring plan's cycle invoice stays unpaid past its grace period,
 * billing puts the plan's visits from that cycle's first day on hold with
 * {@link com.homeservice.api.scheduling.agreement.AgreementService#setUnpaidHold}: the ones not yet
 * provider-confirmed and outside the lock window are skipped (the others go ahead and are
 * reported), no new ones are generated, and once the invoice is paid the skipped ones starting
 * after the lock window are restored (Design §6.3, Plan P1.R1).
 * The agreement keeps its status.
 * <p>
 * <b>Holidays.</b> A recurring slot on one of the market's public holidays (markets
 * {@code BusinessCalendarService}) is kept, skipped or moved, by the agreement's
 * {@link com.homeservice.api.scheduling.agreement.HolidayRule}.
 * <p>
 * <b>Internal</b>: the package-private types here (transition tables, the planner, the generator,
 * timer handlers, mapping) and {@code scheduling.persistence}.
 * <p>
 * <b>Market scope.</b> Every published method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one.
 */
@NamedInterface("agreement")
@NullMarked
package com.homeservice.api.scheduling.agreement;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
