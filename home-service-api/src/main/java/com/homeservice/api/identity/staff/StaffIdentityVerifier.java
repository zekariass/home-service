package com.homeservice.api.identity.staff;

/**
 * Port to the staff identity provider (open decision D5): verifies what the provider returned after
 * the staff user signed in there.
 */
public interface StaffIdentityVerifier {

	/**
	 * @throws StaffSignInUnavailableException (503) while no provider is configured
	 * @throws StaffSignInRejectedException (401) if the credential is not valid
	 */
	VerifiedStaffIdentity verify(StaffCredential credential);

}
