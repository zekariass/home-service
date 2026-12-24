package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.scheduling.policy.PolicyKind;

/**
 * A change request needs a policy that was not in force when the agreement was made, so nothing
 * can say what it costs: it is refused rather than assumed free (P0.22). The API answers 409.
 */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "No policy of this kind applies to the agreement.")
public class PolicyNotConfiguredException extends RuntimeException {

	private final PolicyKind kind;

	public PolicyNotConfiguredException(UUID agreementId, PolicyKind kind) {
		super("Agreement " + agreementId + " has no " + kind + " policy");
		this.kind = kind;
	}

	public PolicyKind kind() {
		return this.kind;
	}

}
