package com.homeservice.api.support.web;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.support.SafeguardingBadRequestException;
import com.homeservice.api.support.SosAlertService;
import com.homeservice.api.support.SosAlertStatus;
import com.homeservice.api.support.SosPermissions;
import com.homeservice.api.support.web.SosMessages.AdminSosAlertPageResponse;
import com.homeservice.api.support.web.SosMessages.AdminSosAlertResponse;
import com.homeservice.api.support.web.SosMessages.AdminSosResolutionInput;
import com.homeservice.api.support.web.SosMessages.LockVersionInput;

/**
 * SOS alerts for staff (support.yaml {@code /api/v1/admin/sos-alerts}): the Admin live board polls the
 * list and shows the alerts above the visits. Responses carry the location only for staff with
 * {@link SosPermissions#VIEW_ALERTS}, with {@code Cache-Control: no-store}; staff with only
 * {@link SosPermissions#VIEW_VISITS} get the location-free "SOS active" list.
 */
@RestController
@RequestMapping("/api/v1/admin/sos-alerts")
class AdminSosAlertController {

	private final SosAlertService alerts;

	private final SafeguardingCallers callers;

	AdminSosAlertController(SosAlertService alerts, SafeguardingCallers callers) {
		this.alerts = alerts;
		this.callers = callers;
	}

	@GetMapping
	AdminSosAlertPageResponse listAdminSosAlerts(@RequestParam(required = false) @Nullable List<SosAlertStatus> status,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit, HttpServletResponse response) {
		Actor staff = this.callers.staff();
		boolean withLocation = this.callers.has(SosPermissions.VIEW_ALERTS);
		if (!withLocation) {
			// The location-free "SOS active" list of the live board (file header, THE LIVE BOARD).
			this.callers.staff(SosPermissions.VIEW_VISITS);
		}
		List<SosAlertStatus> statuses = (status == null) ? List.of() : status;
		if (new HashSet<>(statuses).size() != statuses.size()) {
			throw new SafeguardingBadRequestException("status has duplicate items");
		}
		return SafeguardingCallers.noStore(response,
				AdminSosAlertPageResponse.from(
						this.alerts.list(staff, withLocation, statuses, cursor, SafeguardingCallers.limit(limit)),
						SosAlertService.POLL_AFTER_SECONDS));
	}

	@PostMapping("/{alertId}/acknowledgement")
	AdminSosAlertResponse acknowledgeAdminSosAlert(@PathVariable UUID alertId, @Valid @RequestBody LockVersionInput body,
			HttpServletResponse response) {
		Actor staff = this.callers.staff(SosPermissions.RESPOND, SosPermissions.VIEW_ALERTS);
		return SafeguardingCallers.noStore(response,
				AdminSosAlertResponse.from(this.alerts.acknowledge(staff, alertId, body.lockVersion())));
	}

	/**
	 * Not validated with {@code @Valid}: a resolution without an outcome is a 422 from the transition
	 * table's guard, so that nothing dismisses an alert without a recorded outcome.
	 */
	@PostMapping("/{alertId}/resolution")
	AdminSosAlertResponse resolveAdminSosAlert(@PathVariable UUID alertId, @RequestBody AdminSosResolutionInput body,
			HttpServletResponse response) {
		Actor staff = this.callers.staff(SosPermissions.RESPOND, SosPermissions.VIEW_ALERTS);
		Long lockVersion = body.lockVersion();
		if (lockVersion == null || lockVersion < 0) {
			throw new SafeguardingBadRequestException("lockVersion is required");
		}
		String note = body.note();
		if (note != null && (note.isEmpty() || note.length() > 500)) {
			throw new SafeguardingBadRequestException("note is 1 to 500 characters");
		}
		return SafeguardingCallers.noStore(response, AdminSosAlertResponse
			.from(this.alerts.resolve(staff, alertId, lockVersion, body.outcome(), note, body.caseId())));
	}

}
