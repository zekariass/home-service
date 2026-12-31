/**
 * <b>Booking</b> module.
 * <p>
 * Requests, review, offers and their revisions, offer expiry and acceptance (Design §15.2,
 * §6.1, §6.2, §8.3). Accepting an offer creates the agreement through the scheduling module's API
 * and its first invoice through billing's; the agreement records themselves live in scheduling.
 * <p>
 * Published: {@link com.homeservice.api.booking.RequestService} and
 * {@link com.homeservice.api.booking.OfferService}, the views and inputs they take and return,
 * their exceptions, the status enums, and the events
 * {@link com.homeservice.api.booking.RequestStatusChanged},
 * {@link com.homeservice.api.booking.OfferVersionStatusChanged} and
 * {@link com.homeservice.api.booking.OfferAccepted} (IDs only, no personal data). Statuses change
 * only through the transition tables {@code RequestLifecycle} and {@code OfferLifecycle}.
 * {@link com.homeservice.api.booking.OfferService#recipientOf} tells the fulfilment module who
 * receives an agreed service ({@link com.homeservice.api.booking.RequestRecipient}, without contact
 * details), for its recipient-only check-in code.
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Booking")
@NullMarked
package com.homeservice.api.booking;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
