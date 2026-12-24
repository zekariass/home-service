package com.homeservice.api.administration.versioning;

import java.util.Objects;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * Who does something to a configuration version, through which channel and why. Recorded in the
 * status history and the audit log.
 *
 * @param actor who does it; staff for Admin actions
 * @param source the channel, lower-case kebab case, for example {@code admin-console} or
 * {@code config-import}
 * @param reason why, if given (shown in Admin, so never secrets or personal data)
 */
public record ConfigAction(Actor actor, String source, @Nullable String reason) {

	private static final Pattern KEBAB = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	public ConfigAction {
		Objects.requireNonNull(actor, "actor");
		Objects.requireNonNull(source, "source");
		if (!KEBAB.matcher(source).matches()) {
			throw new IllegalArgumentException(
					"Source must be lower-case kebab case, for example 'admin-console': " + source);
		}
		if (reason != null && reason.isBlank()) {
			reason = null;
		}
	}

	/** An action without a reason. */
	public static ConfigAction by(Actor actor, String source) {
		return new ConfigAction(actor, source, null);
	}

	/** The same action with a reason. */
	public ConfigAction because(String reason) {
		return new ConfigAction(this.actor, this.source, reason);
	}

}
