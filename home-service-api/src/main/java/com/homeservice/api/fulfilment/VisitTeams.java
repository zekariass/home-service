package com.homeservice.api.fulfilment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.AssignmentStatus;
import com.homeservice.api.assignment.StaffingNotFoundException;
import com.homeservice.api.assignment.StaffingService;
import com.homeservice.api.assignment.StaffingView;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;

/**
 * The team of a visit: the ACCEPTED assignments of its occurrence, read through the assignment
 * module's published staffing read (fulfilment.yaml, "A provider sees a visit only while they hold an
 * ACCEPTED assignment on its occurrence, as LEAD or HELPER"). A read without locks: a step reads it
 * again after it locked the occurrence row, so a release that committed before is seen.
 */
@Component
class VisitTeams {

	private final StaffingService staffing;

	VisitTeams(StaffingService staffing) {
		this.staffing = staffing;
	}

	/** An ACCEPTED assignment of the occurrence. */
	record Member(UUID assignmentId, UUID providerId, String displayName, AssignmentRole role) {

	}

	/** The ACCEPTED assignments, the lead first. */
	record Team(List<Member> members) {

		Team {
			members = List.copyOf(members);
		}

		Optional<Member> of(UUID providerId) {
			return this.members.stream().filter(member -> member.providerId().equals(providerId)).findFirst();
		}

		Optional<Member> lead() {
			return this.members.stream().filter(member -> member.role() == AssignmentRole.LEAD).findFirst();
		}

		Set<UUID> helperAssignmentIds() {
			return this.members.stream()
				.filter(member -> member.role() == AssignmentRole.HELPER)
				.map(Member::assignmentId)
				.collect(Collectors.toUnmodifiableSet());
		}

	}

	/** The occurrence's team; empty when the market has no such occurrence or it was never staffed. */
	Team team(UUID occurrenceId) {
		StaffingView view;
		try {
			view = this.staffing.getWithoutStandings(occurrenceId);
		}
		catch (OccurrenceNotFoundException | StaffingNotFoundException ex) {
			return new Team(List.of());
		}
		List<Member> members = new ArrayList<>();
		for (StaffingView.Slot slot : view.slots()) {
			StaffingView.Summary current = slot.current();
			if (current != null && current.status() == AssignmentStatus.ACCEPTED) {
				members.add(new Member(current.assignmentId(), current.providerId(), current.displayName(),
						slot.role()));
			}
		}
		members.sort(Comparator.comparing((Member member) -> member.role() != AssignmentRole.LEAD));
		return new Team(members);
	}

}
