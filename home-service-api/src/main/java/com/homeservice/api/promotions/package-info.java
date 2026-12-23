/**
 * <b>Promotions and referrals</b> module.
 * <p>
 * Promotion codes, referral tracking and service credits (Design §15.2, §6.8).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Promotions and referrals")
package com.homeservice.api.promotions;

import org.springframework.modulith.ApplicationModule;
