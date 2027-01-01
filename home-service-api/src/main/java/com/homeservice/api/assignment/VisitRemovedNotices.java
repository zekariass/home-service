package com.homeservice.api.assignment;

import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.NotificationRequest;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.TemplateArgument;
import com.homeservice.api.scheduling.agreement.AgreementService;

/**
 * Tells a provider that a visit was removed from their work: their offered or accepted assignment
 * ended because the occurrence ended (skipped, rescheduled or cancelled, for example while a
 * recurring plan's visits are on hold for an unpaid cycle). Design §6.3: "The provider is told";
 * decided by the owner, 2027-01-01 (PR #128, open question 1).
 * <p>
 * Notification type {@value #TYPE}, to the provider, with the visit's local date and time only (no
 * customer data). The dispatch is idempotent per assignment event, so a redelivered event sends
 * once. The texts are each market's notification templates (seeded by assignment's migrations).
 */
@Component
class VisitRemovedNotices {

	static final String TYPE = "assignment.visit-removed";

	/** The provider knew of the work: it was offered to them or they accepted it. */
	private static final Set<AssignmentStatus> KNOWN_TO_PROVIDER = EnumSet.of(AssignmentStatus.OFFERED,
			AssignmentStatus.AWAITING_RESPONSE, AssignmentStatus.ACCEPTED);

	private final AssignmentService assignments;

	private final AgreementService agreements;

	private final NotificationService notifications;

	VisitRemovedNotices(AssignmentService assignments, AgreementService agreements, NotificationService notifications) {
		this.assignments = assignments;
		this.agreements = agreements;
		this.notifications = notifications;
	}

	@ApplicationModuleListener
	void on(AssignmentStatusChanged event) {
		if (event.from() == null || !KNOWN_TO_PROVIDER.contains(event.from()) || event.to().holdsSlot()) {
			return;
		}
		AssignmentView.End ended = this.assignments.get(event.assignmentId()).ended();
		if (ended == null || ended.reason() != AssignmentEndReason.OCCURRENCE_ENDED) {
			return;
		}
		ZonedDateTime start = this.agreements.occurrence(event.occurrenceId()).localStart();
		this.notifications.dispatch(new NotificationRequest(event.eventId(), TYPE, Recipient.provider(event.providerId()),
				null, Map.of("visitDate", TemplateArgument.date(start.toLocalDate()), "visitTime",
						TemplateArgument.time(start.toLocalTime()))));
	}

}
