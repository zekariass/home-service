package com.homeservice.api.identity.web;

import java.util.List;
import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.session.SessionService;
import com.homeservice.api.identity.session.SignInService;
import com.homeservice.api.shared.client.ClientAddresses;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Sign-in, refresh, sign-out, the current principal and step-up. The first three are public and
 * act in the market of the {@code X-Market} header; the others act in the signed-in user's market.
 * A success status other than 200 is declared with {@code @ResponseStatus}, so the OpenAPI document
 * derived from the code states it as the contract does.
 * <p>
 * Every answer that carries a token is sent with {@code Cache-Control: no-store} and
 * {@code Pragma: no-cache} (RFC 6749 §5.1), so no browser, proxy or HTTP cache keeps it. Set here,
 * they replace Spring Security's default cache headers for these answers.
 * <p>
 * Sending and verifying codes are limited per client (contract identity.yaml, "PER-CLIENT
 * LIMITS"). The client is the connection's address, or the address the website's server forwards
 * in {@code X-Client-IP} when its {@code X-Service-Key} is valid ({@link ClientAddresses}).
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

	private final SignInService signIn;

	private final SessionService sessions;

	private final MarketPermissions permissions;

	private final ClientAddresses clientAddresses;

	AuthController(SignInService signIn, SessionService sessions, MarketPermissions permissions,
			ClientAddresses clientAddresses) {
		this.signIn = signIn;
		this.sessions = sessions;
		this.permissions = permissions;
		this.clientAddresses = clientAddresses;
	}

	@PostMapping("/otp/challenges")
	@ResponseStatus(HttpStatus.ACCEPTED)
	AuthResponses.OtpChallenge requestSignInChallenge(@Valid @RequestBody AuthRequests.SignInChallenge body,
			HttpServletRequest request,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp) {
		requireMarket();
		return AuthResponses.OtpChallenge.from(signIn.requestSignIn(body.phoneNumber(), body.accountType(),
				body.language(), clientAddresses.of(request, clientIp)));
	}

	@PostMapping("/otp/verifications")
	ResponseEntity<AuthResponses.SessionTokens> verifySignInChallenge(
			@Valid @RequestBody AuthRequests.SignInVerification body, HttpServletRequest request,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp) {
		requireMarket();
		return withToken(AuthResponses.SessionTokens.from(signIn.verifySignIn(body.challengeId(), body.code(),
				body.deviceId(), clientAddresses.of(request, clientIp))));
	}

	@PostMapping("/tokens/refresh")
	ResponseEntity<AuthResponses.SessionTokens> refreshTokens(@Valid @RequestBody AuthRequests.Refresh body) {
		requireMarket();
		return withToken(AuthResponses.SessionTokens.from(sessions.refresh(body.refreshToken(), body.deviceId())));
	}

	@DeleteMapping("/sessions/current")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void signOut() {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		sessions.signOut(Objects.requireNonNull(user.sessionId()));
	}

	@GetMapping("/me")
	AuthResponses.Principal getCurrentPrincipal() {
		AuthenticatedUser user = CurrentUser.require();
		List<Permission> held = (user.isStaff() && MarketScope.current().isPresent()) ? permissions.currentPermissions()
				: List.of();
		return AuthResponses.Principal.from(user, held);
	}

	@PostMapping("/step-up/challenges")
	@ResponseStatus(HttpStatus.ACCEPTED)
	AuthResponses.OtpChallenge requestStepUpChallenge(HttpServletRequest request,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp) {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		return AuthResponses.OtpChallenge.from(signIn.requestStepUp(user, clientAddresses.of(request, clientIp)));
	}

	@PostMapping("/step-up/verifications")
	ResponseEntity<AuthResponses.AccessToken> verifyStepUpChallenge(
			@Valid @RequestBody AuthRequests.StepUpVerification body, HttpServletRequest request,
			@RequestHeader(name = ClientAddresses.CLIENT_IP, required = false) @Nullable String clientIp) {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		return withToken(AuthResponses.AccessToken.from(
				signIn.verifyStepUp(user, body.challengeId(), body.code(), clientAddresses.of(request, clientIp))));
	}

	/** A 200 answer carrying a token: never stored by a cache (RFC 6749 §5.1). */
	private static <T> ResponseEntity<T> withToken(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.PRAGMA, "no-cache").body(body);
	}

	private static void requireMarket() {
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
	}

}
