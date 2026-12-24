/**
 * The API's security configuration, which replaced {@code TemporarySecurityConfiguration}.
 * Internal.
 * <p>
 * The API is an OAuth2 resource server for its own access tokens (Design §15.1). Public: health,
 * info, reading markets, and the three sign-in operations (requesting a code, verifying it,
 * refreshing tokens). Every other {@code /api/v1} request needs a valid access token. Anything else
 * is denied. Errors are RFC 9457 problems with the correlation ID, like every other error.
 * <p>
 * <b>Market of a request.</b> A customer or provider always acts in their account's market: the
 * request runs in that market's scope, and an {@code X-Market} header naming another market is
 * answered with 403. Staff name the market with {@code X-Market} (read by the shared
 * {@code MarketScopeFilter}), and their permissions are checked in it by
 * {@link com.homeservice.api.identity.MarketPermissions}.
 */
@NullMarked
package com.homeservice.api.identity.security;

import org.jspecify.annotations.NullMarked;
