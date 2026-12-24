package com.homeservice.api.identity.staff;

/**
 * The staff identity provider placeholder: refuses every sign-in until D5 is decided and its
 * adapter is built.
 * <p>
 * OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 2, decision D5).
 */
public class DisabledStaffIdentityVerifier implements StaffIdentityVerifier {

	@Override
	public VerifiedStaffIdentity verify(StaffCredential credential) {
		throw new StaffSignInUnavailableException();
	}

}
