package com.homeservice.api.support.web;

import java.time.Instant;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.shared.access.SensitiveDetailsAccess;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.support.SafeguardingClearances;
import com.homeservice.api.support.SafeguardingNotFoundException;
import com.homeservice.api.support.SafeguardingPermissions;
import com.homeservice.api.support.SafeguardingRequirements;
import com.homeservice.api.support.SensitiveDetailsAccessLogService;
import com.homeservice.api.support.SensitiveDetailsAccessView;
import com.homeservice.api.support.web.SafeguardingResponses.AccessPageResponse;
import com.homeservice.api.support.web.SafeguardingResponses.ClearanceResponse;
import com.homeservice.api.support.web.SafeguardingResponses.RequirementsResponse;

/**
 * The safeguarding requirements, a provider's clearance and the access log in Admin (support.yaml
 * {@code getAdminSafeguardingRequirements}, {@code getAdminProviderSafeguardingClearance},
 * {@code listAdminSensitiveDetailsAccessLog}).
 */
@RestController
@RequestMapping("/api/v1/admin/safeguarding")
class AdminSafeguardingController {

	private static final String CODE = "^[a-z][a-z0-9]*(-[a-z0-9]+)*$";

	private final SafeguardingRequirements requirements;

	private final SafeguardingClearances clearances;

	private final SensitiveDetailsAccessLogService accessLog;

	private final SafeguardingCallers callers;

	AdminSafeguardingController(SafeguardingRequirements requirements, SafeguardingClearances clearances,
			SensitiveDetailsAccessLogService accessLog, SafeguardingCallers callers) {
		this.requirements = requirements;
		this.clearances = clearances;
		this.accessLog = accessLog;
		this.callers = callers;
	}

	@GetMapping("/requirements")
	RequirementsResponse getAdminSafeguardingRequirements(HttpServletResponse response) {
		this.callers.staff(SafeguardingPermissions.VIEW);
		return SafeguardingCallers.noStore(response, RequirementsResponse
			.from(this.requirements.current().orElseThrow(SafeguardingNotFoundException::new)));
	}

	@GetMapping("/providers/{providerId}/clearance")
	ClearanceResponse getAdminProviderSafeguardingClearance(@PathVariable UUID providerId,
			@RequestParam @Pattern(regexp = CODE) String serviceCode,
			@RequestParam(required = false) @Nullable UUID customerId, HttpServletResponse response) {
		this.callers.staff(SafeguardingPermissions.VIEW);
		boolean vetting = this.callers.has(SafeguardingPermissions.VIEW_VETTING_DETAILS);
		return SafeguardingCallers.noStore(response,
				ClearanceResponse.from(this.clearances.check(providerId, serviceCode, customerId), vetting));
	}

	@GetMapping("/access-log")
	AccessPageResponse listAdminSensitiveDetailsAccessLog(@RequestParam(required = false) @Nullable UUID customerId,
			@RequestParam(required = false) @Nullable UUID accessorId,
			@RequestParam(required = false) @Size(max = 60) @Pattern(regexp = "^[a-z]+\\.[a-z]+(-[a-z]+)*$") @Nullable String recordType,
			@RequestParam(required = false) @Nullable UUID recordId,
			@RequestParam(required = false) @Size(max = 60) @Pattern(regexp = "^[a-z]+(-[a-z]+)*$") @Nullable String purpose,
			@RequestParam(required = false) SensitiveDetailsAccess.@Nullable Outcome outcome,
			@RequestParam(required = false) @Nullable Instant from, @RequestParam(required = false) @Nullable Instant to,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.VIEW_ACCESS_LOG);
		SensitiveDetailsAccessView.Filter filter = new SensitiveDetailsAccessView.Filter(customerId, accessorId,
				recordType, recordId, purpose, (outcome == null) ? null : outcome.name(), from, to);
		return SafeguardingCallers.noStore(response,
				AccessPageResponse.from(this.accessLog.list(staff, filter, cursor, SafeguardingCallers.limit(limit))));
	}

}
