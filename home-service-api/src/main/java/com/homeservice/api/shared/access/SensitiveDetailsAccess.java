package com.homeservice.api.shared.access;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * One access to sensitive household details, data classified CHILD_OR_ELDERLY (support.yaml
 * SensitiveDetailsAccessEntry): who, which household's details, in which record and sections, and
 * why. IDs and codes only: never the details, a name, a contact detail or free text. The recorder
 * adds the time, the market and the request's correlation ID.
 *
 * @param accessor who saw them
 * @param basis what allowed it
 * @param customerId the household whose details they were (the recipient customer, support.yaml Q5)
 * @param recordType the record shown, {@code <module>.<record>}, for example {@code booking.request}
 * @param recordId the record's ID
 * @param sections which parts were shown, as codes, for example {@code form-answers}
 * @param purpose why, fixed by the operation, for example {@code request-review} (Q11)
 * @param operationId the API operation, or the internal operation, that showed them
 * @param outcome GRANTED, or DENIED for a refused explicit read
 */
public record SensitiveDetailsAccess(Accessor accessor, Basis basis, UUID customerId, String recordType,
		UUID recordId, List<String> sections, String purpose, String operationId, Outcome outcome) {

	private static final Pattern RECORD_TYPE = Pattern.compile("[a-z]+\\.[a-z]+(-[a-z]+)*");

	private static final Pattern CODE = Pattern.compile("[a-z]+(-[a-z]+)*");

	private static final Pattern OPERATION = Pattern.compile("[A-Za-z][A-Za-z0-9.-]{0,99}");

	public SensitiveDetailsAccess {
		Objects.requireNonNull(accessor, "accessor");
		Objects.requireNonNull(basis, "basis");
		Objects.requireNonNull(customerId, "customerId");
		Objects.requireNonNull(recordId, "recordId");
		Objects.requireNonNull(outcome, "outcome");
		require(recordType, RECORD_TYPE, 60, "recordType");
		require(purpose, CODE, 60, "purpose");
		require(operationId, OPERATION, 100, "operationId");
		sections = List.copyOf(sections);
		if (sections.isEmpty() || sections.stream().distinct().count() != sections.size()) {
			throw new IllegalArgumentException("sections are at least one code, each once");
		}
		sections.forEach(section -> require(section, CODE, 60, "sections"));
	}

	private static void require(String value, Pattern pattern, int maxLength, String name) {
		Objects.requireNonNull(value, name);
		if (value.length() > maxLength || !pattern.matcher(value).matches()) {
			throw new IllegalArgumentException(name + " is not a valid code");
		}
	}

	/** A staff user's access, allowed by their permission. */
	public static SensitiveDetailsAccess byStaff(UUID staffUserId, String permission, UUID customerId,
			String recordType, UUID recordId, List<String> sections, String purpose, String operationId) {
		return new SensitiveDetailsAccess(new Accessor(AccessorType.STAFF, staffUserId),
				new Basis(BasisKind.STAFF_PERMISSION, permission, null), customerId, recordType, recordId, sections,
				purpose, operationId, Outcome.GRANTED);
	}

	/** The assigned provider's access to their job, allowed by their ACCEPTED assignment. */
	public static SensitiveDetailsAccess byAssignedProvider(UUID providerId, UUID assignmentId, UUID customerId,
			String recordType, UUID recordId, List<String> sections, String purpose, String operationId) {
		return new SensitiveDetailsAccess(new Accessor(AccessorType.PROVIDER, providerId),
				new Basis(BasisKind.ASSIGNED_PROVIDER, null, assignmentId), customerId, recordType, recordId, sections,
				purpose, operationId, Outcome.GRANTED);
	}

	/** Who saw the details: a staff user's ID, or the provider record's ID. */
	public record Accessor(AccessorType type, UUID id) {

		public Accessor {
			Objects.requireNonNull(type, "type");
			Objects.requireNonNull(id, "id");
		}

	}

	public enum AccessorType {

		STAFF, PROVIDER

	}

	/**
	 * What allowed the access: a staff permission (with its code), or the provider's assignment (with
	 * its ID).
	 */
	public record Basis(BasisKind kind, @Nullable String permission, @Nullable UUID assignmentId) {

		public Basis {
			Objects.requireNonNull(kind, "kind");
			if ((kind == BasisKind.STAFF_PERMISSION) != (permission != null)
					|| (kind == BasisKind.ASSIGNED_PROVIDER) != (assignmentId != null)) {
				throw new IllegalArgumentException("A staff basis names its permission, a provider basis its assignment");
			}
		}

	}

	public enum BasisKind {

		STAFF_PERMISSION, ASSIGNED_PROVIDER

	}

	public enum Outcome {

		GRANTED, DENIED

	}

}
