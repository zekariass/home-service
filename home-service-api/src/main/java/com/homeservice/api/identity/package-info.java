/**
 * <b>Identity and access</b> module.
 * <p>
 * Phone OTP, sessions and tokens, roles, and permissions limited to a market (Design §15.2,
 * §15.10).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Identity and access")
package com.homeservice.api.identity;

import org.springframework.modulith.ApplicationModule;
