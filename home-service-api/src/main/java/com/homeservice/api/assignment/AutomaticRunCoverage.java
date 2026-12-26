package com.homeservice.api.assignment;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Whether an automatic run is working on an occurrence (assignment.yaml AUTOMATIC ASSIGNMENT,
 * "Pause and take-over"; P1.C3-C Q9, Q13): while a run is RUNNING or PAUSED, staff cannot create
 * an assignment or a replacement on a slot it covers, or change the occurrence's slots, and are
 * answered with 409 {@code automatic-run-active}. Asked under the staffing record's lock, which a
 * run's start takes first too, so a staff write never misses a run's start.
 * <p>
 * P1.C3 builds the automatic runs and answers from their records; until then no occurrence has a
 * run, so this answers false. The check stays in every staff write so that P1.C3 only changes this
 * class.
 */
@Component
class AutomaticRunCoverage {

	/**
	 * Whether an active run covers the slot, or, for {@code slotId} null, whether one is active on
	 * the occurrence at all (a change of its slots).
	 */
	boolean covers(UUID occurrenceId, @Nullable UUID slotId) {
		return false;
	}

	/** @throws AutomaticRunActiveException if an active run covers the slot (or the occurrence) */
	void requireNone(UUID occurrenceId, @Nullable UUID slotId) {
		if (covers(occurrenceId, slotId)) {
			throw new AutomaticRunActiveException();
		}
	}

}
