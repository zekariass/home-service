/**
 * <b>Provider assignment</b> module.
 * <p>
 * Candidate search and ranking, manual and automatic assignment, accept and decline, expiry,
 * reassignment and replacement (Design §15.2, §8.1, §8.2).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Provider assignment")
package com.homeservice.api.assignment;

import org.springframework.modulith.ApplicationModule;
