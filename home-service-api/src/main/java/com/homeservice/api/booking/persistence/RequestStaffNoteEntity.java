package com.homeservice.api.booking.persistence;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * An operator's reason for changing a request or withdrawing it at the customer's wish: a row of
 * {@code request_staff_notes}. Often the customer's own words, so it is kept here, where it can be
 * erased, and never in the append-only status history or audit log. {@link #toString} leaves the
 * text out.
 */
@Entity
@Table(name = "request_staff_notes")
public class RequestStaffNoteEntity extends MarketScopedEntity {

	/** What a note is the reason for. */
	public enum Kind {

		/** A change of the request's details ({@code updateAdminRequest}). */
		CHANGE,

		/** The request's withdrawal at the customer's wish ({@code withdrawRequestOnBehalf}). */
		WITHDRAWAL,

		/** The request's decline by staff ({@code declineRequest}). */
		DECLINE,

		/** The withdrawal of an offer version by staff ({@code withdrawOffer}). */
		OFFER_WITHDRAWAL

	}

	@Column(name = "request_id", nullable = false, updatable = false)
	private UUID requestId;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, updatable = false, length = 20)
	private Kind kind;

	@Column(name = "text", nullable = false, length = 500)
	private String text;

	@Column(name = "staff_id", nullable = false, updatable = false)
	private UUID staffId;

	/** For JPA. */
	protected RequestStaffNoteEntity() {
		this.requestId = new UUID(0, 0);
		this.kind = Kind.CHANGE;
		this.text = "";
		this.staffId = new UUID(0, 0);
	}

	public RequestStaffNoteEntity(UUID requestId, Kind kind, String text, UUID staffId) {
		this.requestId = Objects.requireNonNull(requestId, "requestId");
		this.kind = Objects.requireNonNull(kind, "kind");
		this.text = Objects.requireNonNull(text, "text");
		this.staffId = Objects.requireNonNull(staffId, "staffId");
	}

	/** The ID, once saved. */
	public UUID id() {
		return Objects.requireNonNull(getId(), "The note is not saved yet");
	}

	public UUID getRequestId() {
		return this.requestId;
	}

	public Kind getKind() {
		return this.kind;
	}

	public String getText() {
		return this.text;
	}

	public UUID getStaffId() {
		return this.staffId;
	}

	/** Without the text, which can be personal data. */
	@Override
	public String toString() {
		return "RequestStaffNoteEntity[id=" + getId() + ", kind=" + this.kind + "]";
	}

}
