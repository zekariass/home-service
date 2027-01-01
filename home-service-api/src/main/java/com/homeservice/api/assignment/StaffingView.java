package com.homeservice.api.assignment;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/**
 * An occurrence's staffing record (assignment.yaml AdminOccurrenceStaffing, RECORDS). The pin is
 * personal data: the web layer leaves it out for a caller without {@code booking.view-requests}.
 * @param escalatedAt when the record was first escalated (ESCALATION AND THE QUEUE)
 * @param escalated whether it is escalated now: it was escalated, and a slot that has not ENDED is
 * not FILLED or shows an attention code
 * @param lockVersion the record's version: it changes with every change of its slots or of any of
 * its assignments; 0 for the default record of an occurrence not yet staffed
 */
public record StaffingView(UUID occurrenceId, UUID agreementId, String agreementReference, AgreementKind agreementKind,
		AgreementStatus agreementStatus, String serviceCode, String variantCode, String riskTierCode,
		OccurrenceStatus occurrenceStatus, Instant startsAt, Instant endsAt, ZoneId timeZone,
		@Nullable UUID serviceZoneId, @Nullable GeoPoint serviceLocation, List<Slot> slots,
		@Nullable Instant escalatedAt, boolean escalated, long lockVersion) {

	public StaffingView {
		slots = List.copyOf(slots);
	}

	/** A team slot, with its derived status (STATUS DOMAINS). */
	public record Slot(UUID slotId, AssignmentRole role, @Nullable String skillCode, StaffingSlotStatus status,
			@Nullable Summary current, @Nullable Summary pending, List<Summary> past,
			List<StaffingAttention> attention) {

		public Slot {
			past = List.copyOf(past);
			attention = List.copyOf(attention);
		}

	}

	/** One assignment of a slot, in brief. */
	public record Summary(UUID assignmentId, UUID providerId, String providerReference, String displayName,
			AssignmentStatus status, boolean override, Instant createdAt, @Nullable Instant respondBy,
			@Nullable Instant acceptedAt, @Nullable Instant endedAt, @Nullable AssignmentEndReason endReason,
			@Nullable UUID replacesAssignmentId, long lockVersion) {

	}

}
