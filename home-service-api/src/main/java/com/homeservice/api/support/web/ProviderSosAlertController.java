package com.homeservice.api.support.web;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;

import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.support.SosAlertService;
import com.homeservice.api.support.SosAlertView;
import com.homeservice.api.support.web.SosMessages.MySosAlertResponse;
import com.homeservice.api.support.web.SosMessages.SosAlertInput;

/**
 * The provider's SOS button (support.yaml {@code /api/v1/provider/sos-alerts}): their own alerts only,
 * in the market of their token, which identity's filter has entered before this handler and before
 * any transaction. The raise is NEVER REFUSED to a signed-in provider: the only refusals are 401 and
 * 403. A body that cannot be read (not JSON, a wrong type, an unsupported media type) is answered by
 * this controller's handlers as a raise without a body, so it is dropped, never refused.
 */
@RestController
class ProviderSosAlertController {

	private static final String RAISE = "raiseMySosAlert";

	private final SosAlertService alerts;

	ProviderSosAlertController(SosAlertService alerts) {
		this.alerts = alerts;
	}

	/** 201 for a new alert, 200 for the provider's alert that was already open. */
	@PostMapping("/api/v1/provider/sos-alerts")
	@ResponseStatus(HttpStatus.CREATED)
	@AlsoAnswers(HttpStatus.OK)
	ResponseEntity<MySosAlertResponse> raiseMySosAlert(@RequestBody(required = false) @Nullable SosAlertInput body) {
		UUID account = provider();
		return answer(this.alerts.raise(account, (body == null) ? null : body.fix(),
				(body == null) ? null : body.occurrenceId()));
	}

	@GetMapping("/api/v1/provider/sos-alerts/{alertId}")
	MySosAlertResponse getMySosAlert(@PathVariable UUID alertId) {
		return MySosAlertResponse.from(this.alerts.mine(provider(), alertId));
	}

	/** A body that cannot be read: the alert is raised without it. */
	@ExceptionHandler({ HttpMessageNotReadableException.class, HttpMediaTypeNotSupportedException.class })
	ResponseEntity<MySosAlertResponse> raiseWithoutTheBody(Exception unreadable, HandlerMethod handler)
			throws Exception {
		if (!RAISE.equals(handler.getMethod().getName())) {
			throw unreadable;
		}
		return answer(this.alerts.raise(provider(), null, null));
	}

	private static ResponseEntity<MySosAlertResponse> answer(SosAlertView.Raised raised) {
		return ResponseEntity.status(raised.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.body(MySosAlertResponse.from(raised.alert()));
	}

	/** The signed-in provider's account ID; 401 without a token, 403 for customers and staff. */
	private static UUID provider() {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		if (user.type() != PrincipalType.PROVIDER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

}
