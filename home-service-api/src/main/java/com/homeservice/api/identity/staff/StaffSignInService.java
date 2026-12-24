package com.homeservice.api.identity.staff;

import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.identity.persistence.StaffUserEntity;
import com.homeservice.api.identity.persistence.StaffUserRepository;
import com.homeservice.api.identity.session.AccessTokenIssuer;
import com.homeservice.api.identity.session.IssuedAccessToken;
import com.homeservice.api.identity.session.TokenClaims;

/**
 * Signs a staff user in: the identity provider verifies them, MFA is mandatory (Design §15.10), and
 * only a known, active staff user gets a token. Staff tokens have their own audience, so no
 * customer or provider token is ever accepted where a staff token is needed. Staff get no refresh
 * token until D5 settles how staff sessions work.
 */
@Service
public class StaffSignInService {

	private static final Logger log = LoggerFactory.getLogger(StaffSignInService.class);

	private final StaffIdentityVerifier verifier;

	private final StaffUserRepository staffUsers;

	private final AccessTokenIssuer accessTokens;

	public StaffSignInService(StaffIdentityVerifier verifier, StaffUserRepository staffUsers,
			AccessTokenIssuer accessTokens) {
		this.verifier = verifier;
		this.staffUsers = staffUsers;
		this.accessTokens = accessTokens;
	}

	/**
	 * @throws StaffSignInUnavailableException (503) while no identity provider is configured (D5)
	 * @throws StaffSignInRejectedException (401) if MFA was not used or the user is unknown or disabled
	 */
	@Transactional(readOnly = true)
	public IssuedAccessToken signIn(StaffCredential credential) {
		VerifiedStaffIdentity identity = verifier.verify(credential);
		if (!identity.methods().contains(TokenClaims.METHOD_MFA)) {
			log.warn("Staff sign-in refused: the identity provider did not assert MFA");
			throw new StaffSignInRejectedException();
		}
		StaffUserEntity staffUser = staffUsers
			.findByIdentityProviderAndExternalSubject(identity.identityProvider(), identity.subject())
			.filter(StaffUserEntity::isActive)
			.orElseThrow(StaffSignInRejectedException::new);
		log.info("Staff user {} signed in", staffUser.getId());
		return accessTokens.issueForStaff(Objects.requireNonNull(staffUser.getId()), identity.authenticatedAt(),
				identity.methods());
	}

}
