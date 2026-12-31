/**
 * <b>Fulfilment</b> module.
 * <p>
 * Visit progression, check-in codes, overtime extensions, evidence, exceptions, and attendance
 * for placements (Design §15.2, §6.5, §6.6). P1.E1a: the visit day of an occurrence (fulfilment.yaml,
 * VISIT-DAY TRANSITIONS): en route, check-in with the customer's code, their QR value or a GPS fix
 * (verified by operations), start, completion, the provider no-show (MISSED), the late check-in
 * alert and the visit alerts.
 * <p>
 * <b>Published API.</b> {@link com.homeservice.api.fulfilment.ProviderVisitService} (the lead
 * provider's steps), {@link com.homeservice.api.fulfilment.CustomerVisitService} (the recipient's
 * check-in code) and {@link com.homeservice.api.fulfilment.StaffVisitService} (staff), with their
 * views and exceptions. The occurrence's status stays scheduling's: every step moves it through
 * scheduling's published {@code OccurrenceVisitDay}, in the same transaction as the visit record.
 * <p>
 * <b>Lock order</b> (fulfilment.yaml CONCURRENCY, after assignment's): (0) timers (schedule, cancel,
 * reschedule), (V) the visit row, (5) scheduling's occurrence row, then the visit's own rows (check-in,
 * attempts, GPS fixes, alerts), and StatusHistory and AuditLog last. An alert's acknowledgement or
 * resolution by staff locks only the alert row. Rows are locked by ID, then read again.
 * <p>
 * <b>Secrets.</b> The check-in code and QR value are derived from a random per-visit seed with a
 * keyed HMAC ({@code home-service.fulfilment.secrets.check-in-code-key}); neither is stored, logged,
 * audited or returned to staff or providers, and a code is compared in constant time. Exact GPS
 * coordinates are kept only until their retention ends, and every read of them is audited.
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Fulfilment")
@NullMarked
package com.homeservice.api.fulfilment;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
