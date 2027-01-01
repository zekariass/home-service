package com.homeservice.api.communications.web;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.communications.ContactLogPermissions;
import com.homeservice.api.communications.ContactLogService;
import com.homeservice.api.communications.FollowUpTaskFilter;
import com.homeservice.api.communications.FollowUpTaskService;
import com.homeservice.api.communications.FollowUpTaskStatus;
import com.homeservice.api.communications.InvalidContactLogInputException;
import com.homeservice.api.communications.RecordRef;
import com.homeservice.api.communications.RecordTimelineService;
import com.homeservice.api.communications.TimelineItemKind;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * Staff's contact panel, follow-up tasks and record timelines in Admin (communications.yaml
 * {@code logAdminContact}, {@code listAdminContacts}, {@code createAdminFollowUpTask},
 * {@code listAdminFollowUpTasks}, {@code completeAdminFollowUpTask}, {@code reassignAdminFollowUpTask}
 * and {@code getAdminRecordTimeline}), in the market named by {@code X-Market}. Checks, in order:
 * Spring binds and validates the body and parameters (400 for a malformed body, an unknown field or a
 * value out of bounds); the caller must be a signed-in staff user (401, 403), {@code X-Market} must name
 * a market (400), and the caller must hold the operation's permissions (403); then the Idempotency-Key,
 * record type and cursor are checked (400), then whether the caller may see the record (404), and last
 * the input's rules (422).
 */
@RestController
class ContactLogController {

	/** booking.yaml {@code Limit}: the default page size. */
	private static final int DEFAULT_LIMIT = 50;

	private final ContactLogService contacts;

	private final FollowUpTaskService tasks;

	private final RecordTimelineService timelines;

	private final ContactLogCallers callers;

	ContactLogController(ContactLogService contacts, FollowUpTaskService tasks, RecordTimelineService timelines,
			ContactLogCallers callers) {
		this.contacts = contacts;
		this.tasks = tasks;
		this.timelines = timelines;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/contacts")
	ContactLogResponses.ContactPageResponse listAdminContacts(@RequestParam String recordType,
			@RequestParam UUID recordId, @RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		UUID staff = this.callers.staff(ContactLogPermissions.VIEW_CONTACTS);
		return ContactLogResponses.ContactPageResponse.from(this.contacts.list(
				ContactLogCallers.record(recordType, recordId), staff, ContactLogCursors.decode(cursor), limit(limit)));
	}

	@PostMapping("/api/v1/admin/contacts")
	@ResponseStatus(HttpStatus.CREATED)
	ContactLogResponses.ContactResponse logAdminContact(
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody ContactLogRequests.ContactInput body) {
		UUID staff = this.callers.staff(ContactLogPermissions.RECORD_CONTACTS, ContactLogPermissions.VIEW_CONTACTS);
		String key = ContactLogCallers.idempotencyKey(idempotencyKey);
		return ContactLogResponses.ContactResponse.from(this.contacts.log(body.toContact(), staff, key));
	}

	@GetMapping("/api/v1/admin/follow-up-tasks")
	ContactLogResponses.FollowUpTaskPageResponse listAdminFollowUpTasks(
			@RequestParam(required = false) @Nullable UUID ownerId,
			@RequestParam(required = false) @Nullable String recordType,
			@RequestParam(required = false) @Nullable UUID recordId,
			@RequestParam(required = false) @Nullable List<FollowUpTaskStatus> status,
			@RequestParam(required = false) @Nullable Boolean overdue,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		UUID staff = this.callers.staff(ContactLogPermissions.VIEW_CONTACTS);
		RecordRef record = null;
		if (recordType != null && recordId != null) {
			record = ContactLogCallers.record(recordType, recordId);
		}
		else if (recordType != null || recordId != null) {
			throw new InvalidContactLogInputException((recordType == null) ? "/recordType" : "/recordId",
					"record_type_and_id_required");
		}
		Set<FollowUpTaskStatus> statuses = (status == null || status.isEmpty()) ? Set.of() : EnumSet.copyOf(status);
		return ContactLogResponses.FollowUpTaskPageResponse.from(this.tasks.list(
				new FollowUpTaskFilter(ownerId, record, statuses, Boolean.TRUE.equals(overdue)), staff,
				ContactLogCursors.decode(cursor), limit(limit)));
	}

	@PostMapping("/api/v1/admin/follow-up-tasks")
	@ResponseStatus(HttpStatus.CREATED)
	ContactLogResponses.FollowUpTaskResponse createAdminFollowUpTask(
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody ContactLogRequests.FollowUpTaskInput body) {
		UUID staff = this.callers.staff(ContactLogPermissions.RECORD_CONTACTS, ContactLogPermissions.VIEW_CONTACTS);
		String key = ContactLogCallers.idempotencyKey(idempotencyKey);
		return ContactLogResponses.FollowUpTaskResponse
			.from(this.tasks.create(body.record().toRecord(), body.toFollowUp(), staff, key));
	}

	@PostMapping("/api/v1/admin/follow-up-tasks/{taskId}/completion")
	ContactLogResponses.FollowUpTaskResponse completeAdminFollowUpTask(@PathVariable UUID taskId,
			@Valid @RequestBody ContactLogRequests.FollowUpTaskCompletionInput body) {
		UUID staff = this.callers.staff(ContactLogPermissions.RECORD_CONTACTS, ContactLogPermissions.VIEW_CONTACTS);
		return ContactLogResponses.FollowUpTaskResponse
			.from(this.tasks.complete(taskId, body.lockVersion(), body.note(), staff));
	}

	@PostMapping("/api/v1/admin/follow-up-tasks/{taskId}/owner")
	ContactLogResponses.FollowUpTaskResponse reassignAdminFollowUpTask(@PathVariable UUID taskId,
			@Valid @RequestBody ContactLogRequests.FollowUpTaskReassignmentInput body) {
		UUID staff = this.callers.staff(ContactLogPermissions.RECORD_CONTACTS, ContactLogPermissions.VIEW_CONTACTS);
		return ContactLogResponses.FollowUpTaskResponse
			.from(this.tasks.reassign(taskId, body.lockVersion(), body.ownerId(), staff));
	}

	@GetMapping("/api/v1/admin/timelines/{recordType}/{recordId}")
	ContactLogResponses.TimelinePageResponse getAdminRecordTimeline(@PathVariable String recordType,
			@PathVariable UUID recordId, @RequestParam(required = false) @Nullable List<TimelineItemKind> kind,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		UUID staff = this.callers.staff(ContactLogPermissions.VIEW_TIMELINES);
		RecordRef record = ContactLogCallers.record(recordType, recordId);
		Set<TimelineItemKind> kinds = (kind == null || kind.isEmpty()) ? Set.of() : EnumSet.copyOf(kind);
		return ContactLogResponses.TimelinePageResponse.from(this.timelines.timeline(record, staff, kinds,
				this.callers.has(ContactLogPermissions.VIEW_CONTACTS), ContactLogCursors.decode(cursor),
				limit(limit)));
	}

	private static int limit(@Nullable Integer limit) {
		return (limit != null) ? limit : DEFAULT_LIMIT;
	}

}
