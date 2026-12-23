/**
 * <b>Administration and audit</b> module.
 * <p>
 * Controlled transitions, maker-checker approvals, configuration history and audit events
 * (Design §15.2, §9).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Administration and audit")
package com.homeservice.api.administration;

import org.springframework.modulith.ApplicationModule;
