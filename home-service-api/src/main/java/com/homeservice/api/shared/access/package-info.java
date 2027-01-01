/**
 * Access to people's data, for the modules below identity and for every module:
 * <p>
 * <b>Staff access</b> for the modules that identity itself depends on (the markets module): who the
 * signed-in staff user is, the permissions they hold, and whether they are the owner account.
 * <p>
 * The identity module implements {@link com.homeservice.api.shared.access.StaffAccess}. Other
 * modules use identity's own published API ({@code MarketPermissions}, {@code CurrentUser})
 * instead; this port exists because identity already uses the markets module (phone numbers), so
 * the markets module cannot use identity without a cycle, as with {@code CurrencyDefinitions} and
 * {@code MarketLookup} in the other direction.
 * <p>
 * <b>The access log</b> of sensitive household details (Design §12.2: "childcare and elderly details are
 * visible only to the assigned provider and authorised staff, and every access is logged"; §15.5;
 * support.yaml, ACCESS LOG; Plan P1.S1).
 * <ul>
 * <li>{@link com.homeservice.api.shared.access.SensitiveDetailsAccessLog}: what every module that
 * shows data classified CHILD_OR_ELDERLY to staff or a provider calls, BEFORE the data leaves the
 * server. It throws {@link com.homeservice.api.shared.access.AccessLogUnavailableException} (503)
 * when the access cannot be recorded, so nothing is shown (fail closed), also while no recorder
 * exists.</li>
 * <li>{@link com.homeservice.api.shared.access.SensitiveDetailsAccessRecorder}: the SPI the support
 * module implements (one bean).</li>
 * </ul>
 * An entry holds IDs and codes only, never the details themselves.
 */
@NamedInterface("access")
@NullMarked
package com.homeservice.api.shared.access;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
