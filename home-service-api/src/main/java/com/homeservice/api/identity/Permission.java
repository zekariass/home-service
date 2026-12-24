package com.homeservice.api.identity;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A staff permission, named {@code <module>.<action>}, for example {@code billing.approve-refund}.
 * Each module declares the permissions its actions need. Roles grant permissions, and a role is
 * assigned to a staff user in one market, so a permission always holds in a market (Design §9.2).
 * @param code the permission's code
 */
public record Permission(String code) implements Comparable<Permission> {

	/** Same rule as the {@code staff_role_permissions.permission} column. */
	static final Pattern FORMAT = Pattern.compile("[a-z]+(\\.[a-z0-9-]+)+");

	public Permission {
		Objects.requireNonNull(code, "code");
		if (code.length() > 100 || !FORMAT.matcher(code).matches()) {
			throw new IllegalArgumentException("A permission is <module>.<action> in lower case, at most 100 characters: " + code);
		}
	}

	public static Permission of(String code) {
		return new Permission(code);
	}

	@Override
	public int compareTo(Permission other) {
		return code.compareTo(other.code);
	}

	@Override
	public String toString() {
		return code;
	}

}
