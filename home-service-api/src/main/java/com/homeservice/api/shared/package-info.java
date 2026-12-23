/**
 * <b>Shared kernel and infrastructure</b> module, used by every other module: money, IDs, clock,
 * market scoping, events, outbox, timers and webhook inbox (Design §15.2, §15.8, §15.9), plus the
 * web infrastructure every request goes through (problem-details errors and correlation IDs).
 * <p>
 * <b>How other modules may use it.</b> This is a normal, closed Spring Modulith module, and every
 * other module may depend on what it publishes:
 * <ul>
 * <li>Types directly in this package are its API.</li>
 * <li>A sub-package is published by annotating its {@code package-info.java} with
 * {@link org.springframework.modulith.NamedInterface @NamedInterface}, for example
 * {@code @NamedInterface("money")} on {@code shared.money}. The shared kernel is published this
 * way: {@code shared.money} (Money and currencies), {@code shared.id} (UUIDv7),
 * {@code shared.time} (the Clock rule), {@code shared.market} (market scoping),
 * {@code shared.persistence} (entity base classes) and {@code shared.reference} (customer-facing
 * reference codes). A named interface includes its sub-packages, so wiring that must stay
 * internal to a published package is package-private.</li>
 * <li>Any other sub-package, such as {@code shared.web}, is internal: other modules must not
 * use it, and {@code ModularityTests} fails the build if they do.</li>
 * </ul>
 * It is also declared a shared module on {@code HomeServiceApiApplication}
 * ({@code @Modulithic(sharedModules = "shared")}), so module integration tests always bootstrap it.
 * <p>
 * <b>Why not an open module?</b> Spring Modulith's {@code Type.OPEN} would expose every type,
 * including infrastructure internals such as filters, outbox tables and timer runners, and its
 * documentation describes open modules as a migration aid that usually hints at sub-optimal
 * modularisation. Named interfaces keep the published surface explicit and the internals
 * enforceable.
 * <p>
 * The shared module must not depend on any business module.
 */
@ApplicationModule(displayName = "Shared kernel and infrastructure")
package com.homeservice.api.shared;

import org.springframework.modulith.ApplicationModule;
