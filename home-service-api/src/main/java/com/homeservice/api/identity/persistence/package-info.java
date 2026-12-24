/**
 * The identity module's JPA entities and Spring Data repositories. Internal.
 * <p>
 * Accounts, OTP challenges and guards, sessions, refresh tokens, role assignments and approval
 * requests are market-scoped. Staff users and roles are platform-wide, because staff identity is
 * separate from any one market (Design §15.10); what a staff user may do is granted per market by
 * {@link com.homeservice.api.identity.persistence.StaffRoleAssignmentEntity}.
 * <p>
 * No entity's {@code toString} includes a phone number, a code hash or a token hash.
 */
@NullMarked
package com.homeservice.api.identity.persistence;

import org.jspecify.annotations.NullMarked;
