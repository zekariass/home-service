package com.homeservice.api.identity.web;

import java.util.List;
import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.session.SessionService;
import com.homeservice.api.identity.session.SignInService;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Sign-in, refresh, sign-out, the current principal and step-up. The first three are public and
 * act in the market of the {@code X-Market} header; the others act in the signed-in user's market.
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

	private final SignInService signIn;

	private final SessionService sessions;

	private final MarketPermissions permissions;

	AuthController(SignInService signIn, SessionService sessions, MarketPermissions permissions) {
		this.signIn = signIn;
		this.sessions = sessions;
		this.permissions = permissions;
	}

	@PostMapping("/otp/challenges")
	ResponseEntity<AuthResponses.OtpChallenge> requestSignInChallenge(
			@Valid @RequestBody AuthRequests.SignInChallenge body, HttpServletRequest request) {
		requireMarket();
		return ResponseEntity.accepted().body(AuthResponses.OtpChallenge.from(
				signIn.requestSignIn(body.phoneNumber(), body.accountType(), body.language(), request.getRemoteAddr())));
	}

	@PostMapping("/otp/verifications")
	AuthResponses.SessionTokens verifySignInChallenge(@Valid @RequestBody AuthRequests.SignInVerification body,
			HttpServletRequest request) {
		requireMarket();
		return AuthResponses.SessionTokens.from(
				signIn.verifySignIn(body.challengeId(), body.code(), body.deviceId(), request.getRemoteAddr()));
	}

	@PostMapping("/tokens/refresh")
	AuthResponses.SessionTokens refreshTokens(@Valid @RequestBody AuthRequests.Refresh body) {
		requireMarket();
		return AuthResponses.SessionTokens.from(sessions.refresh(body.refreshToken(), body.deviceId()));
	}

	@DeleteMapping("/sessions/current")
	ResponseEntity<Void> signOut() {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		sessions.signOut(Objects.requireNonNull(user.sessionId()));
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/me")
	AuthResponses.Principal getCurrentPrincipal() {
		AuthenticatedUser user = CurrentUser.require();
		List<Permission> held = (user.isStaff() && MarketScope.current().isPresent()) ? permissions.currentPermissions()
				: List.of();
		return AuthResponses.Principal.from(user, held);
	}

	@PostMapping("/step-up/challenges")
	ResponseEntity<AuthResponses.OtpChallenge> requestStepUpChallenge(HttpServletRequest request) {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		return ResponseEntity.accepted()
			.body(AuthResponses.OtpChallenge.from(signIn.requestStepUp(user, request.getRemoteAddr())));
	}

	@PostMapping("/step-up/verifications")
	AuthResponses.AccessToken verifyStepUpChallenge(@Valid @RequestBody AuthRequests.StepUpVerification body,
			HttpServletRequest request) {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		return AuthResponses.AccessToken.from(
				signIn.verifyStepUp(user, body.challengeId(), body.code(), request.getRemoteAddr()));
	}

	private static void requireMarket() {
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
	}

}
