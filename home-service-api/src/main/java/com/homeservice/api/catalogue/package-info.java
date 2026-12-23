/**
 * <b>Service catalogue</b> module.
 * <p>
 * Categories, services, variants, options, form definitions, inclusions and exclusions, risk
 * tiers and translations (Design §15.2, §3, §5).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Service catalogue")
package com.homeservice.api.catalogue;

import org.springframework.modulith.ApplicationModule;
