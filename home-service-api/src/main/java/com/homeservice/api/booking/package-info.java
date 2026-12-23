/**
 * <b>Booking</b> module.
 * <p>
 * Requests, review, offers and their revisions, offer expiry and acceptance (Design §15.2,
 * §6.2). Accepting an offer creates the agreement through the scheduling module's API; the
 * agreement records themselves live in scheduling.
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Booking")
package com.homeservice.api.booking;

import org.springframework.modulith.ApplicationModule;
