package com.homeservice.api.scheduling.agreement;

import java.util.Objects;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * What the job of a new agreement is, beyond its location: what the booking module passes in
 * {@link NewAgreement#jobDetails()} from the accepted offer and its request (Plan P1.A1), and what
 * the agreement keeps as its job-details snapshot (Plan P1.SL2). The assignment module reads it
 * back for eligibility, the staff queue and the provider's job card, since it may not call booking
 * (assignment.yaml, MODULE DEPENDENCIES).
 * <p>
 * The service's risk tier is not passed: scheduling takes it from the catalogue when the agreement
 * is made ({@link AgreedServiceView#riskTierCode()}).
 * <p>
 * <b>Personal data</b> (Design §7.2, §12.2): the recipient's first name and the customer's notes.
 * Scheduling never logs them or puts them in an event, and {@link #toString} leaves them out. A
 * blank value counts as absent and is stored as such.
 *
 * @param serviceCode the catalogue code of the service, for example {@code house-cleaning}
 * (booking's offer version {@code serviceCode})
 * @param variantCode the catalogue code of the variant within that service, for example
 * {@code deep} (booking's offer version {@code variantCode})
 * @param recipientFirstName the first name of the person at home who receives the service, for
 * the provider's job card (assignment.yaml {@code MyJobDetails.customerFirstName}); at most 100
 * characters, or {@code null} if booking has none.
 * OPEN-QUESTION (P1.SL2, Q3): where booking takes it from (the customer profile's
 * {@code firstName}, or the request's recipient contact, whose {@code name} is a full name, booking
 * Q14) is not settled. Scheduling stores what it is given and never derives a first name itself.
 * @param customerNotes the customer's notes for the visit, as written (booking's request
 * {@code customerNotes}); at most 1000 characters, or {@code null} for none. Stored unmasked:
 * assignment masks anything that looks like a phone number before a provider sees them
 * (assignment.yaml, CUSTOMER DATA IN OFFERS AND JOBS).
 */
public record NewJobDetails(String serviceCode, String variantCode, @Nullable String recipientFirstName,
		@Nullable String customerNotes) {

	/** A catalogue code (catalogue.yaml {@code Code}), as the catalogue's tables check it. */
	static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9]*(-[a-z0-9]+)*$");

	static final int MAX_CODE_LENGTH = 60;

	static final int MAX_FIRST_NAME_LENGTH = 100;

	static final int MAX_NOTES_LENGTH = 1000;

	/**
	 * @throws IllegalArgumentException if a code is not a catalogue code, or the first name or the
	 * notes are too long (the message never contains them)
	 */
	public NewJobDetails {
		requireCode(serviceCode, "serviceCode");
		requireCode(variantCode, "variantCode");
		recipientFirstName = optionalText(recipientFirstName, MAX_FIRST_NAME_LENGTH, "recipientFirstName");
		customerNotes = optionalText(customerNotes, MAX_NOTES_LENGTH, "customerNotes");
	}

	private static void requireCode(String code, String name) {
		Objects.requireNonNull(code, name);
		if (code.length() > MAX_CODE_LENGTH || !CODE.matcher(code).matches()) {
			throw new IllegalArgumentException(name + " is not a catalogue code: " + code);
		}
	}

	/**
	 * The value, or {@code null} if it is absent or blank. Its length is counted in characters
	 * (code points), as the contract's {@code maxLength} and PostgreSQL's {@code char_length} do.
	 */
	private static @Nullable String optionalText(@Nullable String value, int maxLength, String name) {
		if (value == null || value.isBlank()) {
			return null;
		}
		if (value.codePointCount(0, value.length()) > maxLength) {
			throw new IllegalArgumentException(name + " is longer than " + maxLength + " characters");
		}
		return value;
	}

	/** Leaves out the first name and the notes, which are personal data. */
	@Override
	public String toString() {
		return "NewJobDetails[serviceCode=" + this.serviceCode + ", variantCode=" + this.variantCode
				+ ", recipientFirstName=" + presence(this.recipientFirstName) + ", customerNotes="
				+ presence(this.customerNotes) + "]";
	}

	static String presence(@Nullable String value) {
		return (value != null) ? "[redacted]" : "none";
	}

}
