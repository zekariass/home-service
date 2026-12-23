/**
 * <b>Fulfilment</b> module.
 * <p>
 * Visit progression, check-in codes, overtime extensions, evidence, exceptions, and attendance
 * for placements (Design §15.2, §6.5, §6.6).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Fulfilment")
package com.homeservice.api.fulfilment;

import org.springframework.modulith.ApplicationModule;
