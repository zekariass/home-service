/**
 * Staff access for the modules that identity itself depends on (the markets module): who the
 * signed-in staff user is, the permissions they hold, and whether they are the owner account.
 * <p>
 * The identity module implements {@link com.homeservice.api.shared.access.StaffAccess}. Other
 * modules use identity's own published API ({@code MarketPermissions}, {@code CurrentUser})
 * instead; this port exists because identity already uses the markets module (phone numbers), so
 * the markets module cannot use identity without a cycle, as with {@code CurrencyDefinitions} and
 * {@code MarketLookup} in the other direction.
 */
@NamedInterface("access")
@NullMarked
package com.homeservice.api.shared.access;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
