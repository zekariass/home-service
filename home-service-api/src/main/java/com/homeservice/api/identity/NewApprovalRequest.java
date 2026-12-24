package com.homeservice.api.identity;

import java.util.Objects;
import java.util.UUID;

/**
 * What a requesting module asks a checker to approve.
 * @param action what is to be done, as {@code <module>.<action>}, for example
 * {@code billing.manual-refund}
 * @param subjectType the kind of record the action is about, defined by the requesting module
 * @param subjectId the record's ID
 * @param summary a short text for the checker, at most 500 characters. It must not contain
 * personal data: the checker opens the record itself for the details.
 * @param requiredPermission the permission a checker must hold in the market
 */
public record NewApprovalRequest(String action, String subjectType, UUID subjectId, String summary,
		Permission requiredPermission) {

	public NewApprovalRequest {
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(subjectType, "subjectType");
		Objects.requireNonNull(subjectId, "subjectId");
		Objects.requireNonNull(summary, "summary");
		Objects.requireNonNull(requiredPermission, "requiredPermission");
		if (action.length() > 100 || !Permission.FORMAT.matcher(action).matches()) {
			throw new IllegalArgumentException("An action is <module>.<action> in lower case: " + action);
		}
		if (subjectType.isBlank() || subjectType.length() > 64) {
			throw new IllegalArgumentException("The subject type is 1 to 64 characters");
		}
		if (summary.isBlank() || summary.length() > 500) {
			throw new IllegalArgumentException("The summary is 1 to 500 characters");
		}
	}

}
