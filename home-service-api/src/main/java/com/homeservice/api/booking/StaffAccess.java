package com.homeservice.api.booking;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * The staff user a staff operation runs for, and whether they may see safeguarding answers (they
 * hold {@code booking.view-safeguarding-details} in the current market). The web layer checks the
 * operation's own permission before calling.
 *
 * @param staffId the staff user's ID
 * @param safeguarding whether safeguarding answers are shown to them (and their access audited)
 */
public record StaffAccess(UUID staffId, boolean safeguarding) {

	public StaffAccess {
		Objects.requireNonNull(staffId, "staffId");
	}

	public Actor actor() {
		return Actor.staff(this.staffId.toString());
	}

}
