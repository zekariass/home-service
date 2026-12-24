/**
 * Phone OTP: challenges, codes, brute-force protection and send limits. Internal.
 * <p>
 * The protections, each with an illustrative limit from {@code home-service.identity.otp}:
 * <ul>
 * <li>a code works for a short time and for a limited number of wrong attempts per challenge;</li>
 * <li>wrong codes for a phone, across its challenges, lock the phone for a while (PostgreSQL row
 * {@code otp_guards}, locked for every verification, so concurrent guesses are counted exactly);</li>
 * <li>codes for one phone are spaced out and limited per window (PostgreSQL);</li>
 * <li>codes requested from one client address are limited per window (Redis, Design §15.1).</li>
 * </ul>
 * Codes reach the phone through the {@link com.homeservice.api.identity.otp.OtpSender} port. The
 * fake adapter keeps them in memory for tests. The real one comes with notifications (P0.14) and
 * the SMS provider (P1.G2).
 */
@NullMarked
package com.homeservice.api.identity.otp;

import org.jspecify.annotations.NullMarked;
