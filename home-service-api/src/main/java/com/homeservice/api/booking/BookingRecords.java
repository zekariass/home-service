package com.homeservice.api.booking;

/** The record types, timer actions and sources booking writes to the history, audit log and timers. */
final class BookingRecords {

	/** A request's status history and audit entries. */
	static final String REQUEST = "booking.request";

	/** An offer version's status history and timers. */
	static final String OFFER_VERSION = "booking.offer-version";

	/** An offer's audit entries. */
	static final String OFFER = "booking.offer";

	/** Timer action: expire a sent offer version at its {@code expiresAt}. */
	static final String EXPIRE_ACTION = "booking.offer-version.expire";

	/** Source of a customer's own actions (website, app or payment-link web checkout). */
	static final String CUSTOMER_SOURCE = "customer-api";

	/** Source of a staff action in Admin. */
	static final String STAFF_SOURCE = "admin-console";

	/**
	 * The status history's reason for a transition with a customer's own reason. The history can
	 * never be erased, so the customer's words are kept on the booking record instead, where they
	 * can be.
	 */
	static final String CUSTOMER_REASON = "customer-provided";

	/**
	 * The status history's reason for a transition whose staff reason is kept as an erasable staff
	 * note (P1.A1b): only the note's ID, never its text, which can be the customer's words.
	 */
	static String staffNoteReason(java.util.UUID noteId) {
		return "staff-note:" + noteId;
	}

	/** Source of the booking module's own reactions and timers. */
	static final String SYSTEM_SOURCE = "booking-system";

	private BookingRecords() {
	}

	/** The idempotency key of a version's expiry timer (booking.yaml guidance). */
	static String expiryKey(java.util.UUID offerId, int version) {
		return "booking.offer-expiry:" + offerId + ":" + version;
	}

}
