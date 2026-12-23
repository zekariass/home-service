/**
 * <b>Customer</b> module.
 * <p>
 * Customer profiles, addresses, household preferences, preferred and blocked providers, and
 * business accounts (Design §15.2).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Customer")
package com.homeservice.api.customer;

import org.springframework.modulith.ApplicationModule;
