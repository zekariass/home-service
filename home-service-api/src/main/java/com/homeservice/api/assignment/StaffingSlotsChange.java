package com.homeservice.api.assignment;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The whole set of an occurrence's team slots ({@code replaceAdminStaffingSlots}).
 * @param lockVersion the staffing record's lockVersion the caller read
 */
public record StaffingSlotsChange(long lockVersion, List<Slot> slots) {

	public StaffingSlotsChange {
		slots = List.copyOf(slots);
	}

	/** A slot to keep ({@code slotId} given) or to add. */
	public record Slot(@Nullable UUID slotId, AssignmentRole role, @Nullable String skillCode) {

		public Slot {
			Objects.requireNonNull(role, "role");
		}

	}

}
