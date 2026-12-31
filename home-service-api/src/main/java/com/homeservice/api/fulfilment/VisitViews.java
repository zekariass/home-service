package com.homeservice.api.fulfilment;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.fulfilment.persistence.CheckInEntity;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.FulfilmentQueries;
import com.homeservice.api.fulfilment.persistence.GpsFixEntity;
import com.homeservice.api.fulfilment.persistence.GpsFixRepository;
import com.homeservice.api.fulfilment.persistence.VisitAlertEntity;
import com.homeservice.api.fulfilment.persistence.VisitAlertRepository;
import com.homeservice.api.fulfilment.persistence.VisitEntity;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;

/** Maps visit records, with their occurrence and team, to the published views, by hand. */
@Component
class VisitViews {

	private final AgreementService agreements;

	private final CheckInRepository checkIns;

	private final VisitAlertRepository alerts;

	private final GpsFixRepository fixes;

	private final FulfilmentQueries queries;

	private final VisitSettings settings;

	private final VisitRecipients recipients;

	private final Clock clock;

	VisitViews(AgreementService agreements, CheckInRepository checkIns, VisitAlertRepository alerts,
			GpsFixRepository fixes, FulfilmentQueries queries, VisitSettings settings, VisitRecipients recipients,
			Clock clock) {
		this.recipients = recipients;
		this.agreements = agreements;
		this.checkIns = checkIns;
		this.alerts = alerts;
		this.fixes = fixes;
		this.queries = queries;
		this.settings = settings;
		this.clock = clock;
	}

	/**
	 * The provider's view; {@code visit} is null while the occurrence has no visit record yet. A
	 * provider who is not {@code active} is offered no action (ProviderVisitService, Q7).
	 */
	ProviderVisitView provider(OccurrenceView occurrence, @Nullable VisitEntity visit, VisitTeams.Member member,
			boolean active) {
		VisitSettings.Windows windows = this.settings.windows(occurrence);
		Optional<CheckInEntity> checkIn = (visit != null) ? this.checkIns.findByVisitId(visit.id()) : Optional.empty();
		Set<VisitAction> actions = (visit != null && active && member.role() == AssignmentRole.LEAD)
				? actions(occurrence.status(), windows, this.clock.instant()) : Set.of();
		return new ProviderVisitView(occurrence.id(), occurrence.status(), occurrence.startsAt(), occurrence.endsAt(),
				occurrence.timeZone(), member.role(), windows.checkInOpensAt(), windows.checkInClosesAt(),
				(visit != null) ? visit.getDepartedAt() : null,
				checkIn.map(found -> new ProviderVisitView.CheckIn(found.getMethod(), found.getCheckedInAt(),
						found.getVerification())).orElse(null),
				(visit != null) ? visit.getStartedAt() : null, (visit != null) ? visit.getCompletedAt() : null, 0, false,
				actions);
	}

	/**
	 * What the lead can do now. Completion photos and no-access reports are never offered in P1.E1a
	 * (no service is configured for photos, Q9; no-access reports are P1.E1b).
	 */
	static Set<VisitAction> actions(OccurrenceStatus status, VisitSettings.Windows windows, Instant now) {
		Set<VisitAction> actions = EnumSet.noneOf(VisitAction.class);
		switch (status) {
			case PROVIDER_CONFIRMED -> {
				if (windows.enRouteOpen(now)) {
					actions.add(VisitAction.DEPART);
				}
				if (windows.checkInOpen(now)) {
					actions.add(VisitAction.CHECK_IN);
				}
			}
			case EN_ROUTE -> {
				if (windows.checkInOpen(now)) {
					actions.add(VisitAction.CHECK_IN);
				}
			}
			case ARRIVED -> actions.add(VisitAction.START);
			case IN_PROGRESS -> actions.add(VisitAction.COMPLETE);
			default -> {
			}
		}
		return actions;
	}

	/** The staff view of a visit. */
	StaffVisitView staff(VisitEntity visit, VisitTeams.Team team) {
		OccurrenceView occurrence = this.agreements.occurrence(visit.getOccurrenceId());
		AgreementView agreement = this.agreements.get(visit.getAgreementId());
		String serviceCode = this.agreements.agreedService(visit.getAgreementId())
			.orElseThrow(() -> new IllegalStateException("Agreement " + visit.getAgreementId() + " has no service"))
			.serviceCode();
		Set<UUID> present = this.queries.present(visit.id());
		List<StaffVisitView.Member> members = team.members()
			.stream()
			.map(member -> new StaffVisitView.Member(member.assignmentId(), member.providerId(), member.displayName(),
					member.role(), present.contains(member.assignmentId()) ? Attendance.PRESENT : Attendance.NOT_RECORDED))
			.toList();
		Instant now = this.clock.instant();
		Instant lockedUntil = visit.getCodeLockedUntil();
		StaffVisitView.Attempts attempts = new StaffVisitView.Attempts(visit.getWrongCodeAttempts(),
				(lockedUntil != null && lockedUntil.isAfter(now)) ? lockedUntil : null,
				visit.isCodeDisabled() || this.recipients.codeRecipient(agreement).isEmpty());
		Instant completedAt = visit.getCompletedAt();
		StaffVisitView.Completion completion = (completedAt != null)
				? new StaffVisitView.Completion(completedAt, visit.getCompletedRecordedAt(),
						visit.getCompletedByStaffId(), visit.getNoteForCustomer(), 0)
				: null;
		List<VisitAlertView> alerts = this.alerts.findByVisitIdOrderByRaisedAtDescIdDesc(visit.id())
			.stream()
			.map(VisitViews::alert)
			.toList();
		return new StaffVisitView(occurrence.id(), agreement.id(), agreement.payerCustomerId(),
				agreement.recipientCustomerId(), serviceCode, occurrence.status(), occurrence.startsAt(),
				occurrence.endsAt(), occurrence.timeZone(), members, visit.getDepartedAt(),
				this.checkIns.findByVisitId(visit.id()).map(this::checkIn).orElse(null), attempts, visit.getStartedAt(),
				completion, alerts, visit.getVersion());
	}

	private StaffVisitView.CheckIn checkIn(CheckInEntity checkIn) {
		StaffVisitView.GpsEvidence gps = null;
		UUID fixId = checkIn.getGpsFixId();
		if (fixId != null) {
			GpsFixEntity fix = this.fixes.findById(fixId).orElseThrow();
			gps = new StaffVisitView.GpsEvidence(fix.id(), fix.isDelayed(), fix.getReceivedAt(), fix.getDistanceMeters(),
					fix.getAccuracyMeters(), fix.getFixedAt(), checkIn.getGpsReason(), fix.getRetainedUntil());
		}
		return new StaffVisitView.CheckIn(checkIn.id(), checkIn.getMethod(), checkIn.getCheckedInAt(),
				checkIn.getRecordedAt(), checkIn.isLate(), checkIn.getRecordedByStaffId(), checkIn.getConfirmedThrough(),
				gps, checkIn.getVerification(), checkIn.getDecidedByStaffId(), checkIn.getDecidedAt(),
				checkIn.getNote());
	}

	static VisitAlertView alert(VisitAlertEntity alert) {
		return new VisitAlertView(alert.id(), alert.getOccurrenceId(), alert.getKind(), alert.getStatus(),
				alert.getRaisedAt(), alert.getAcknowledgedAt(), alert.getAcknowledgedBy(), alert.getResolvedAt(),
				alert.getResolvedBy(), alert.getOutcome(), alert.getNote(), alert.getVersion());
	}

}
