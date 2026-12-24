/**
 * <b>Administration and audit</b> module.
 * <p>
 * Controlled transitions, maker-checker approvals, configuration history and audit events
 * (Design §15.2, §9).
 * <p>
 * Published API so far:
 * <ul>
 * <li>{@link com.homeservice.api.administration.StatusHistory}: the append-only status history
 * every module writes, one row per status transition, and reads as a timeline per record (Design
 * §8.5). Transitions themselves are decided by the shared {@code statemachine} engine.</li>
 * <li>{@link com.homeservice.api.administration.AuditLog}: the tamper-evident, hash-chained audit
 * log of high-impact administrative and financial actions (Design §15.5), with chain
 * verification and a {@link com.homeservice.api.administration.AuditDetailsRedactor redaction
 * hook}.</li>
 * </ul>
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@NullMarked
@ApplicationModule(displayName = "Administration and audit")
package com.homeservice.api.administration;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
