package com.homeservice.api.support.web;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.support.MeetAndGreetService;
import com.homeservice.api.support.MeetAndGreetStatus;
import com.homeservice.api.support.MeetAndGreetView;
import com.homeservice.api.support.SafeguardingBadRequestException;
import com.homeservice.api.support.SafeguardingPermissions;
import com.homeservice.api.support.web.SafeguardingRequests.CancellationInput;
import com.homeservice.api.support.web.SafeguardingRequests.DecisionInput;
import com.homeservice.api.support.web.SafeguardingRequests.OutcomeInput;
import com.homeservice.api.support.web.SafeguardingRequests.RescheduleInput;
import com.homeservice.api.support.web.SafeguardingRequests.RevocationInput;
import com.homeservice.api.support.web.SafeguardingRequests.ScheduleInput;
import com.homeservice.api.support.web.SafeguardingResponses.MeetAndGreetPageResponse;
import com.homeservice.api.support.web.SafeguardingResponses.MeetAndGreetResponse;

/** Meet-and-greets in Admin (support.yaml {@code /api/v1/admin/safeguarding/meet-and-greets}). */
@RestController
@RequestMapping("/api/v1/admin/safeguarding/meet-and-greets")
class AdminMeetAndGreetController {

	private static final String PATH = "/api/v1/admin/safeguarding/meet-and-greets/";

	private final MeetAndGreetService meetAndGreets;

	private final SafeguardingCallers callers;

	AdminMeetAndGreetController(MeetAndGreetService meetAndGreets, SafeguardingCallers callers) {
		this.meetAndGreets = meetAndGreets;
		this.callers = callers;
	}

	@GetMapping
	MeetAndGreetPageResponse listAdminMeetAndGreets(@RequestParam(required = false) @Nullable UUID providerId,
			@RequestParam(required = false) @Nullable UUID customerId,
			@RequestParam(required = false) @Nullable List<MeetAndGreetStatus> status,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor, HttpServletResponse response) {
		this.callers.staff(SafeguardingPermissions.VIEW);
		List<MeetAndGreetStatus> statuses = (status == null) ? List.of() : status;
		if (new HashSet<>(statuses).size() != statuses.size()) {
			throw new SafeguardingBadRequestException("status has duplicate items");
		}
		return SafeguardingCallers.noStore(response, MeetAndGreetPageResponse
			.from(this.meetAndGreets.list(providerId, customerId, statuses, cursor, SafeguardingCallers.limit(limit))));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ResponseEntity<MeetAndGreetResponse> scheduleAdminMeetAndGreet(
			@RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody ScheduleInput body) {
		Actor staff = this.callers.staff(SafeguardingPermissions.MANAGE_MEET_AND_GREETS, SafeguardingPermissions.VIEW);
		MeetAndGreetView created = this.meetAndGreets.schedule(staff, SafeguardingCallers.idempotencyKey(idempotencyKey),
				new MeetAndGreetView.Schedule(body.providerId(), body.context().requestId(), body.context().agreementId(),
						body.mode(), body.scheduledStart(), body.scheduledEnd(), body.note()));
		return ResponseEntity.created(URI.create(PATH + created.id()))
			.header(HttpHeaders.CACHE_CONTROL, "no-store")
			.body(MeetAndGreetResponse.from(created, false));
	}

	@GetMapping("/{meetAndGreetId}")
	MeetAndGreetResponse getAdminMeetAndGreet(@PathVariable UUID meetAndGreetId, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.VIEW);
		boolean withNotes = this.callers.has(SafeguardingPermissions.VIEW_NOTES);
		return SafeguardingCallers.noStore(response,
				MeetAndGreetResponse.from(this.meetAndGreets.get(staff, meetAndGreetId, withNotes), !withNotes));
	}

	@PostMapping("/{meetAndGreetId}/rescheduling")
	MeetAndGreetResponse rescheduleAdminMeetAndGreet(@PathVariable UUID meetAndGreetId,
			@Valid @RequestBody RescheduleInput body, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.MANAGE_MEET_AND_GREETS, SafeguardingPermissions.VIEW);
		return SafeguardingCallers.noStore(response, MeetAndGreetResponse.from(this.meetAndGreets.reschedule(staff,
				meetAndGreetId, body.lockVersion(), body.mode(), body.scheduledStart(), body.scheduledEnd(), body.note()),
				false));
	}

	@PostMapping("/{meetAndGreetId}/outcome")
	MeetAndGreetResponse recordAdminMeetAndGreetOutcome(@PathVariable UUID meetAndGreetId,
			@Valid @RequestBody OutcomeInput body, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.MANAGE_MEET_AND_GREETS, SafeguardingPermissions.VIEW);
		return SafeguardingCallers.noStore(response,
				MeetAndGreetResponse.from(this.meetAndGreets.recordOutcome(staff, meetAndGreetId, body.lockVersion(),
						body.result(), body.heldAt(), body.mode(), body.conductedBy(), body.note()), false));
	}

	@PostMapping("/{meetAndGreetId}/decision")
	MeetAndGreetResponse decideAdminMeetAndGreet(@PathVariable UUID meetAndGreetId,
			@Valid @RequestBody DecisionInput body, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.APPROVE, SafeguardingPermissions.VIEW);
		return SafeguardingCallers.noStore(response, MeetAndGreetResponse.from(
				this.meetAndGreets.decide(staff, meetAndGreetId, body.lockVersion(), body.decision(), body.note()),
				false));
	}

	@PostMapping("/{meetAndGreetId}/cancellation")
	MeetAndGreetResponse cancelAdminMeetAndGreet(@PathVariable UUID meetAndGreetId,
			@Valid @RequestBody CancellationInput body, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.MANAGE_MEET_AND_GREETS, SafeguardingPermissions.VIEW);
		return SafeguardingCallers.noStore(response, MeetAndGreetResponse.from(
				this.meetAndGreets.cancel(staff, meetAndGreetId, body.lockVersion(), body.reasonCode(), body.note()),
				false));
	}

	@PostMapping("/{meetAndGreetId}/revocation")
	MeetAndGreetResponse revokeAdminMeetAndGreet(@PathVariable UUID meetAndGreetId,
			@Valid @RequestBody RevocationInput body, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.APPROVE, SafeguardingPermissions.VIEW);
		return SafeguardingCallers.noStore(response, MeetAndGreetResponse.from(
				this.meetAndGreets.revoke(staff, meetAndGreetId, body.lockVersion(), body.reasonCode(), body.note()),
				false));
	}

}
