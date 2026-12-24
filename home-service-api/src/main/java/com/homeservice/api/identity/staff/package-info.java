/**
 * Staff sign-in. Internal.
 * <p>
 * Staff sign in through a separate identity provider with single sign-on and mandatory MFA (Design
 * §15.10), so a compromised customer account is never one step from Admin. Which provider is open
 * decision D5, and so is how its result reaches the API (an exchanged ID token, or the provider's
 * own access tokens accepted directly).
 * <p>
 * OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 2, decision D5). Only
 * the port exists: {@link com.homeservice.api.identity.staff.StaffIdentityVerifier}, whose default
 * {@link com.homeservice.api.identity.staff.DisabledStaffIdentityVerifier} refuses every sign-in.
 * There is no staff sign-in endpoint yet. Once D5 is decided, an adapter implements the port, and
 * the endpoint is added to the contract.
 */
@NullMarked
package com.homeservice.api.identity.staff;

import org.jspecify.annotations.NullMarked;
