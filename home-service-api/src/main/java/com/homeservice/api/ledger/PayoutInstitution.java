package com.homeservice.api.ledger;

import java.util.Objects;

/**
 * A bank or wallet provider a payout channel pays to (ledger.yaml PayoutInstitution), from the
 * ledger's {@code payoutInstitutions} setting. {@code name} is the institution's own name.
 *
 * @param code its code, for example {@code example-bank}
 * @param name its name, not translated
 */
public record PayoutInstitution(String code, String name) {

	public PayoutInstitution {
		Objects.requireNonNull(code, "code");
		Objects.requireNonNull(name, "name");
		if (!code.matches("[a-z0-9][a-z0-9-]{0,39}") || name.isBlank() || name.length() > 100) {
			throw new IllegalArgumentException("A payout institution needs a code like example-bank and a name");
		}
	}

}
