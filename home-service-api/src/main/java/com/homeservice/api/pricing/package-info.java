/**
 * <b>Pricing</b> module.
 * <p>
 * Pricing models, rules, surcharges, promotions, tax lines, quote calculation and price
 * snapshots (Design §15.2, §5.2).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Pricing")
package com.homeservice.api.pricing;

import org.springframework.modulith.ApplicationModule;
