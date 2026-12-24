/**
 * <b>Identity and access</b> module (Design §15.2, §15.10, §9.2, §16).
 * <p>
 * Customers and providers sign in with a phone OTP. They get a short-lived JWT access token and
 * a single-use refresh token, which rotates on every refresh and is bound to the device's
 * session. Presenting a used refresh token again revokes the whole session. Staff identity is
 * separate: staff sign in through their own identity provider with mandatory MFA (open decision
 * D5, so the port is disabled for now), and their permissions are granted per market through
 * roles.
 * <p>
 * <b>Published API</b>, the only types other modules may use (the types in this package):
 * <ul>
 * <li>{@link com.homeservice.api.identity.CurrentUser} and
 * {@link com.homeservice.api.identity.AuthenticatedUser}: who is making the current request.</li>
 * <li>{@link com.homeservice.api.identity.MarketPermissions} and
 * {@link com.homeservice.api.identity.Permission}: whether the current staff user holds a
 * permission in the current market.</li>
 * <li>{@link com.homeservice.api.identity.ApprovalService}: the maker-checker primitive for
 * high-impact actions.</li>
 * <li>{@link com.homeservice.api.identity.StepUpVerification}: requires a fresh verification
 * before a sensitive action.</li>
 * <li>Their view records and exceptions.</li>
 * </ul>
 * <b>Internal</b>: {@code identity.config}, {@code identity.otp}, {@code identity.persistence},
 * {@code identity.security} (the security filter chain, which replaced
 * {@code TemporarySecurityConfiguration}), {@code identity.session}, {@code identity.staff} and
 * {@code identity.web}. The boundary test ({@code ModularityTests}) fails the build when another
 * module uses them.
 * <p>
 * Phone numbers, OTP codes and tokens are personal data or secrets: they are never logged, never
 * put into exception messages, and kept at rest only as hashes (codes and refresh tokens).
 */
@ApplicationModule(displayName = "Identity and access")
@NullMarked
package com.homeservice.api.identity;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
