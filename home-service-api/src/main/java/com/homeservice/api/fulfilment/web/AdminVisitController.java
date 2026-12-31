package com.homeservice.api.fulfilment.web;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.fulfilment.StaffVisitService;
import com.homeservice.api.fulfilment.StaffVisitView;
import com.homeservice.api.identity.MarketPermissionDeniedException;
import com.homeservice.api.identity.Permission;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * Staff's visit-day operations in Admin (fulfilment.yaml, {@code /api/v1/admin/visits} and
 * {@code /api/v1/admin/visit-alerts}): staff need {@code fulfilment.view-visits}, and
 * {@code fulfilment.manage-visits} to change anything, in the market named by {@code X-Market}.
 */
@RestController
class AdminVisitController {

	private final StaffVisitService visits;

	private final FulfilmentCallers callers;

	AdminVisitController(StaffVisitService visits, FulfilmentCallers callers) {
		this.visits = visits;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/visits/{occurrenceId}")
	FulfilmentResponses.AdminVisitResponse getAdminVisit(@PathVariable UUID occurrenceId) {
		this.callers.staff(FulfilmentCallers.VIEW_VISITS);
		return answer(this.visits.get(occurrenceId));
	}

	@PostMapping("/api/v1/admin/visits/{occurrenceId}/check-in")
	FulfilmentResponses.AdminVisitResponse recordAdminVisitCheckIn(@PathVariable UUID occurrenceId,
			@Valid @RequestBody FulfilmentRequests.AdminCheckInInput body) {
		UUID staff = manager();
		return answer(this.visits.recordCheckIn(occurrenceId, body.lockVersion(), body.arrivedAt(),
				body.confirmedThrough(), body.helpers(), body.note(), staff));
	}

	@PostMapping("/api/v1/admin/visits/{occurrenceId}/no-access-decision")
	FulfilmentResponses.AdminVisitResponse decideAdminNoAccessReport(@PathVariable UUID occurrenceId,
			@Valid @RequestBody FulfilmentRequests.AdminNoAccessDecisionInput body) {
		UUID staff = this.callers.staff(FulfilmentCallers.VIEW_VISITS, FulfilmentCallers.DECIDE_NO_ACCESS);
		return answer(this.visits.decideNoAccess(occurrenceId, body.lockVersion(), body.decision(), body.note(), staff));
	}

	@PostMapping("/api/v1/admin/visits/{occurrenceId}/check-in-verification")
	FulfilmentResponses.AdminVisitResponse decideAdminCheckInVerification(@PathVariable UUID occurrenceId,
			@Valid @RequestBody FulfilmentRequests.AdminCheckInVerificationInput body) {
		UUID staff = manager();
		return answer(this.visits.decideCheckIn(occurrenceId, body.lockVersion(),
				body.decision() == FulfilmentRequests.VerificationDecision.VERIFY, body.note(), staff));
	}

	@GetMapping("/api/v1/admin/visits/{occurrenceId}/gps-fixes")
	FulfilmentResponses.AdminGpsFixListResponse listAdminVisitGpsFixes(@PathVariable UUID occurrenceId,
			HttpServletResponse response) {
		UUID staff = this.callers.staffInMarket();
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		for (Permission permission : new Permission[] { FulfilmentCallers.VIEW_VISITS,
				FulfilmentCallers.VIEW_GPS_FIXES }) {
			if (!this.callers.has(permission)) {
				// Every call is audited, a refused one as well.
				this.visits.recordRefusedGpsFixRead(occurrenceId, staff);
				throw new MarketPermissionDeniedException(permission);
			}
		}
		return new FulfilmentResponses.AdminGpsFixListResponse(this.visits.gpsFixes(occurrenceId, staff)
			.stream()
			.map(FulfilmentResponses.AdminGpsFixResponse::from)
			.toList());
	}

	@PostMapping("/api/v1/admin/visits/{occurrenceId}/progress")
	FulfilmentResponses.AdminVisitResponse recordAdminVisitProgress(@PathVariable UUID occurrenceId,
			@Valid @RequestBody FulfilmentRequests.AdminVisitProgressInput body) {
		UUID staff = manager();
		return answer(this.visits.recordProgress(occurrenceId, body.lockVersion(), body.event(), body.occurredAt(),
				body.note(), staff));
	}

	@PostMapping("/api/v1/admin/visits/{occurrenceId}/missed")
	FulfilmentResponses.AdminVisitResponse markAdminVisitMissed(@PathVariable UUID occurrenceId,
			@Valid @RequestBody FulfilmentRequests.AdminNoteInput body) {
		UUID staff = manager();
		return answer(this.visits.markMissed(occurrenceId, body.lockVersion(), body.note(), staff));
	}

	@PostMapping("/api/v1/admin/visit-alerts/{alertId}/acknowledgement")
	FulfilmentResponses.AdminVisitAlertResponse acknowledgeAdminVisitAlert(@PathVariable UUID alertId,
			@Valid @RequestBody FulfilmentRequests.LockVersionInput body) {
		UUID staff = manager();
		return FulfilmentResponses.AdminVisitAlertResponse
			.from(this.visits.acknowledgeAlert(alertId, body.lockVersion(), staff));
	}

	@PostMapping("/api/v1/admin/visit-alerts/{alertId}/resolution")
	FulfilmentResponses.AdminVisitAlertResponse resolveAdminVisitAlert(@PathVariable UUID alertId,
			@Valid @RequestBody FulfilmentRequests.AdminAlertResolutionInput body) {
		UUID staff = this.callers.staff(FulfilmentCallers.VIEW_VISITS);
		return FulfilmentResponses.AdminVisitAlertResponse.from(this.visits.resolveAlert(alertId, body.lockVersion(),
				body.outcome().outcome(), body.note(), this.callers.has(FulfilmentCallers.MANAGE_VISITS),
				this.callers.has(FulfilmentCallers.DECIDE_NO_ACCESS), staff));
	}

	private UUID manager() {
		return this.callers.staff(FulfilmentCallers.VIEW_VISITS, FulfilmentCallers.MANAGE_VISITS);
	}

	private FulfilmentResponses.AdminVisitResponse answer(StaffVisitView view) {
		return FulfilmentResponses.AdminVisitResponse.from(view, this.callers.has(FulfilmentCallers.VIEW_RATINGS));
	}

}
