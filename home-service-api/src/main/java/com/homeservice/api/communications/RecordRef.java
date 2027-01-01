package com.homeservice.api.communications;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One record of any module, by type and ID, named as the status history names record types
 * (communications.yaml RECORDS), for example {@code scheduling.occurrence}. Contacts, follow-up tasks
 * and timelines each name one.
 *
 * @param recordType the record type, lower case, {@code <module>.<kind>}
 * @param recordId the record's ID
 */
public record RecordRef(String recordType, UUID recordId) {

	private static final Pattern TYPE = Pattern.compile("^[a-z]+\\.[a-z-]+$");

	public RecordRef {
		Objects.requireNonNull(recordType, "recordType");
		Objects.requireNonNull(recordId, "recordId");
		if (recordType.length() > 64 || !TYPE.matcher(recordType).matches()) {
			throw new IllegalArgumentException("A record type is <module>.<kind> in lower case: " + recordType);
		}
	}

	public static RecordRef of(String recordType, UUID recordId) {
		return new RecordRef(recordType, recordId);
	}

}
