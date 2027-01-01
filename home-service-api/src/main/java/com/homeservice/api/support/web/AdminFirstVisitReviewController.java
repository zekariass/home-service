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
import com.homeservice.api.support.FirstVisitReviewService;
import com.homeservice.api.support.FirstVisitReviewStatus;
import com.homeservice.api.support.FirstVisitReviewView;
import com.homeservice.api.support.SafeguardingBadRequestException;
import com.homeservice.api.support.SafeguardingPermissions;
import com.homeservice.api.support.SafeguardingQueue;
import com.homeservice.api.support.SafeguardingQueueItemKind;
import com.homeservice.api.support.web.SafeguardingRequests.FindingInput;
import com.homeservice.api.support.web.SafeguardingRequests.ReviewDecisionInput;
import com.homeservice.api.support.web.SafeguardingResponses.FirstVisitReviewPageResponse;
import com.homeservice.api.support.web.SafeguardingResponses.FirstVisitReviewResponse;
import com.homeservice.api.support.web.SafeguardingResponses.QueuePageResponse;

/**
 * First-visit reviews (Q7) and the safeguarding queue in Admin (support.yaml
 * {@code /api/v1/admin/safeguarding/first-visit-reviews} and {@code /queue}). Only the safeguarding
 * officer ({@link SafeguardingPermissions#APPROVE}) decides a review (Q8).
 */
@RestController
@RequestMapping("/api/v1/admin/safeguarding")
class AdminFirstVisitReviewController {

	private final FirstVisitReviewService reviews;

	private final SafeguardingQueue queue;

	private final SafeguardingCallers callers;

	AdminFirstVisitReviewController(FirstVisitReviewService reviews, SafeguardingQueue queue,
			SafeguardingCallers callers) {
		this.reviews = reviews;
		this.queue = queue;
		this.callers = callers;
	}

	@GetMapping("/queue")
	QueuePageResponse listAdminSafeguardingQueue(
			@RequestParam(required = false) @Nullable List<SafeguardingQueueItemKind> kind,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor, HttpServletResponse response) {
		this.callers.staff(SafeguardingPermissions.VIEW);
		List<SafeguardingQueueItemKind> kinds = unique((kind == null) ? List.of() : kind, "kind");
		return SafeguardingCallers.noStore(response,
				QueuePageResponse.from(this.queue.list(kinds, cursor, SafeguardingCallers.limit(limit))));
	}

	@GetMapping("/first-visit-reviews")
	FirstVisitReviewPageResponse listAdminFirstVisitReviews(@RequestParam(required = false) @Nullable UUID providerId,
			@RequestParam(required = false) @Nullable UUID customerId,
			@RequestParam(required = false) @Nullable List<FirstVisitReviewStatus> status,
			@RequestParam(required = false) @Nullable Boolean overdue,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor, HttpServletResponse response) {
		this.callers.staff(SafeguardingPermissions.VIEW);
		List<FirstVisitReviewStatus> statuses = unique((status == null) ? List.of() : status, "status");
		return SafeguardingCallers.noStore(response, FirstVisitReviewPageResponse.from(this.reviews.list(providerId,
				customerId, statuses, Boolean.TRUE.equals(overdue), cursor, SafeguardingCallers.limit(limit))));
	}

	@GetMapping("/first-visit-reviews/{reviewId}")
	FirstVisitReviewResponse getAdminFirstVisitReview(@PathVariable UUID reviewId, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.VIEW);
		boolean withNotes = this.callers.has(SafeguardingPermissions.VIEW_NOTES);
		return SafeguardingCallers.noStore(response,
				FirstVisitReviewResponse.from(this.reviews.get(staff, reviewId, withNotes), !withNotes));
	}

	@PostMapping("/first-visit-reviews/{reviewId}/finding")
	FirstVisitReviewResponse recordAdminFirstVisitReviewFinding(@PathVariable UUID reviewId,
			@Valid @RequestBody FindingInput body, HttpServletResponse response) {
		Actor staff = this.callers.staff(SafeguardingPermissions.RECORD_FIRST_VISIT_REVIEWS,
				SafeguardingPermissions.VIEW);
		FirstVisitReviewView.FindingInput finding = new FirstVisitReviewView.FindingInput(body.method(), body.result(),
				body.performedAt(), body.performedBy(), body.note());
		return SafeguardingCallers.noStore(response, FirstVisitReviewResponse
			.from(this.reviews.recordFinding(staff, reviewId, body.lockVersion(), finding), false));
	}

	@PostMapping("/first-visit-reviews/{reviewId}/decision")
	FirstVisitReviewResponse decideAdminFirstVisitReview(@PathVariable UUID reviewId,
			@Valid @RequestBody ReviewDecisionInput body, HttpServletResponse response) {
		// Only the safeguarding officer decides (Q8: "until the officer has acted").
		Actor staff = this.callers.staff(SafeguardingPermissions.APPROVE, SafeguardingPermissions.VIEW);
		return SafeguardingCallers.noStore(response, FirstVisitReviewResponse
			.from(this.reviews.decide(staff, reviewId, body.lockVersion(), body.decision(), body.note()), false));
	}

	private static <T> List<T> unique(List<T> values, String name) {
		if (new HashSet<>(values).size() != values.size()) {
			throw new SafeguardingBadRequestException(name + " has duplicate items");
		}
		return values;
	}

}
