package com.homeservice.api.booking;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.booking.persistence.RequestStaffNoteEntity;
import com.homeservice.api.booking.persistence.RequestStaffNoteRepository;

/**
 * The reasons staff give, kept as erasable notes on a request ({@code request_staff_notes}) and
 * never in the append-only status history or AuditLog, which carry only
 * {@link BookingRecords#staffNoteReason a reference to the note}: what an operator writes is often
 * what the customer said, and can be personal data.
 * <p>
 * OPEN-QUESTION (P1.A1b, Q-A1b-4, https://github.com/zekariass/home-service/issues/72): how long
 * notes are kept, who may read them and how an erasure request reaches them is not settled.
 * Placeholder: kept with the request.
 */
@Component
class StaffNotes {

	private final RequestStaffNoteRepository notes;

	StaffNotes(RequestStaffNoteRepository notes) {
		this.notes = notes;
	}

	/** Keeps a reason as a note on the request; returns its ID. Call inside the transaction. */
	UUID record(UUID requestId, RequestStaffNoteEntity.Kind kind, String text, StaffAccess staff) {
		return this.notes.saveAndFlush(new RequestStaffNoteEntity(requestId, kind, text, staff.staffId())).id();
	}

	/** A note's text, if it is still kept. */
	Optional<String> text(UUID noteId) {
		return this.notes.findById(noteId).map(RequestStaffNoteEntity::getText);
	}

	/**
	 * Whether a staff reason cannot be kept: it holds a NUL character, which PostgreSQL cannot
	 * store in text, or nothing but blanks. Blanks are Unicode-aware: whitespace, every space
	 * separator (no-break spaces included), line and paragraph separators, control and format
	 * characters (zero-width spaces, for example), which {@link String#isBlank} and
	 * {@link String#strip} do not all treat as blank.
	 */
	static boolean invalid(String reason) {
		return NulCharacters.in(reason) || blank(reason);
	}

	/** Whether the text holds nothing but Unicode blanks (see {@link #invalid}). */
	static boolean blank(String text) {
		return text.codePoints().allMatch(StaffNotes::isBlank);
	}

	private static boolean isBlank(int codePoint) {
		if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
			return true;
		}
		int type = Character.getType(codePoint);
		return type == Character.CONTROL || type == Character.FORMAT;
	}

}
