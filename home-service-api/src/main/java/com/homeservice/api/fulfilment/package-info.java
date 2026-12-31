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
 * <b>Lock order</b> (fulfilment.yaml CONCURRENCY), one cross-module order that extends assignment's
 * (assignment.yaml CONCURRENCY, #86) and the extensions' (fulfilment.yaml, P1.V1, #97): (0) timers
 * (schedule, cancel, reschedule); (S1) the agreement and (S2) the change request (scheduling, the
 * extensions' paths only); assignment's (1) staffing records, (2) assignments, (3) provider locks and
 * (4) blocks and holds; then fulfilment's (P) the provider's wrong-code lock (a code or QR check-in
 * only) and (V) the visit row; (5) scheduling's occurrence row; then the visit's own rows (check-in,
 * attempts, GPS fixes, alerts, notes); and StatusHistory and the AuditLog last. No fulfilment path
 * takes a lock of (S1) to (4), and no assignment or scheduling path takes (P) or (V), so (P) and (V)
 * sit between (4) and (5). A path may skip a step but never goes back to an earlier one. An alert's
 * acknowledgement or resolution by staff locks only the alert row. Rows are locked by ID, then read
 * again.
 * <p>
 * <b>Secrets.</b> The check-in code and QR value are derived from a random per-visit seed with a
 * keyed HMAC ({@code home-service.fulfilment.secrets.check-in-code-key}, with a previous key accepted
 * while configured, for rotation); neither is stored, logged,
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
