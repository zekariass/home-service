/**
 * <b>Reviews, support and safety</b> module.
 * <p>
 * Ratings, complaints, incidents, SOS, safeguarding cases and disputes (Design §15.2, §12).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Reviews, support and safety")
package com.homeservice.api.support;

import org.springframework.modulith.ApplicationModule;
