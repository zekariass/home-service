/**
 * <b>Scheduling and agreements</b> module.
 * <p>
 * Owns the agreement records of Design §4.3: one-time orders, recurring plans and placements,
 * their schedules, the occurrences (visits and shifts) the schedules generate, and change
 * requests (reschedule, skip, pause, extension, scope change, replacement). Also service
 * windows and holiday calendars (Design §15.2, §15.7). The booking module creates an agreement
 * through this module's API when an offer is accepted.
 * <p>
 * Published API so far:
 * <ul>
 * <li>The {@code policy} named interface ({@code scheduling.policy}): cancellation, rescheduling,
 * refund, overtime and replacement policies as versioned configuration, and
 * {@link com.homeservice.api.scheduling.policy.PolicyService} to evaluate them (Design §5.1,
 * §10.7).</li>
 * <li>The {@code agreement} named interface ({@code scheduling.agreement}): agreements, their
 * schedules, occurrences and change requests (Design §4.3, §15.7), through
 * {@link com.homeservice.api.scheduling.agreement.AgreementService} (including
 * {@code createFromAcceptedOffer}, the booking module's entry point) and
 * {@link com.homeservice.api.scheduling.agreement.ChangeRequestService}, and the visit-day steps
 * fulfilment applies with {@link com.homeservice.api.scheduling.agreement.OccurrenceVisitDay}. Its entities are in the
 * internal {@code scheduling.persistence}.</li>
 * </ul>
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Scheduling and agreements")
package com.homeservice.api.scheduling;

import org.springframework.modulith.ApplicationModule;
