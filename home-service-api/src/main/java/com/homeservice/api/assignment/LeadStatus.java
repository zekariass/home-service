package com.homeservice.api.assignment;

import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.scheduling.agreement.LeadEvent;
import com.homeservice.api.scheduling.agreement.OccurrenceLeads;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Keeps the occurrence's status in step with its ACCEPTED lead (assignment.yaml STATUS DOMAINS,
 * the rows assignment drives in {@code scheduling.occurrence}), through scheduling's
 * {@link OccurrenceLeads}:
 * <ul>
 * <li>a LEAD is ACCEPTED and the occurrence is SCHEDULED: confirm-provider;</li>
 * <li>a LEAD is ACCEPTED and the occurrence is PROVIDER_CONFIRMED or EN_ROUTE: replace-lead, since
 * that status means it had a lead, whom the new one replaced;</li>
 * <li>no LEAD is ACCEPTED any more, and the occurrence is PROVIDER_CONFIRMED or EN_ROUTE:
 * release-lead.</li>
 * </ul>
 * Called after a LEAD assignment's change is stored, under the occurrence's lock (lock-order
 * step 5), before the occurrence's StatusHistory (step 6). Helper changes change no occurrence status.
 */
@Component
class LeadStatus {

	private static final Set<OccurrenceStatus> CONFIRMED = Set.of(OccurrenceStatus.PROVIDER_CONFIRMED,
			OccurrenceStatus.EN_ROUTE);

	private final AssignmentQueries assignments;

	private final OccurrenceLeads leads;

	LeadStatus(AssignmentQueries assignments, OccurrenceLeads leads) {
		this.assignments = assignments;
		this.leads = leads;
	}

	/**
	 * An assignment of the occurrence was ACCEPTED or ended; only a LEAD's changes the occurrence.
	 * @param locked the occurrence as read under its lock
	 * @param role the changed assignment's role
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void changed(OccurrenceView locked, AssignmentRole role, Actor actor, String source, @Nullable String reason) {
		if (role != AssignmentRole.LEAD) {
			return;
		}
		boolean lead = this.assignments.forOccurrence(locked.id())
			.stream()
			.anyMatch(row -> row.status().equals(AssignmentStatus.ACCEPTED.name())
					&& row.role().equals(AssignmentRole.LEAD.name()));
		LeadEvent event = event(locked.status(), lead);
		if (event != null) {
			this.leads.apply(locked.id(), event, actor, source, reason);
		}
	}

	/** The lead event for an occurrence in this status, or none. */
	static @Nullable LeadEvent event(OccurrenceStatus status, boolean lead) {
		if (status == OccurrenceStatus.SCHEDULED) {
			return lead ? LeadEvent.CONFIRM_PROVIDER : null;
		}
		if (CONFIRMED.contains(status)) {
			return lead ? LeadEvent.REPLACE_LEAD : LeadEvent.RELEASE_LEAD;
		}
		return null;
	}

}
