package com.homeservice.api.identity.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.identity.ApprovalDecision;
import com.homeservice.api.identity.ApprovalService;
import com.homeservice.api.identity.ApprovalStatus;
import com.homeservice.api.identity.ApprovalView;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.shared.market.MarketScope;

/** Maker-checker decisions by staff, in the market of the {@code X-Market} header. */
@RestController
@RequestMapping("/api/v1/approvals")
class ApprovalController {

	private final ApprovalService approvals;

	ApprovalController(ApprovalService approvals) {
		this.approvals = approvals;
	}

	@GetMapping
	ApprovalList listPendingApprovals() {
		requireStaffMarket();
		return new ApprovalList(approvals.findDecidableByCurrentUser().stream().map(ApprovalResponse::from).toList());
	}

	@PostMapping("/{approvalId}/decision")
	ApprovalResponse decideApproval(@PathVariable UUID approvalId, @Valid @RequestBody DecisionRequest body) {
		requireStaffMarket();
		return ApprovalResponse.from(approvals.decide(approvalId, body.decision(), body.reason()));
	}

	/** Customers and providers are refused first (403), so they never learn about approvals; staff must name a market. */
	private static void requireStaffMarket() {
		CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
	}

	/** Contract schema {@code ApprovalDecisionRequest}. */
	record DecisionRequest(@NotNull ApprovalDecision decision, @Nullable @Size(max = 500) String reason) {

	}

	/** Contract schema {@code ApprovalList}. */
	record ApprovalList(List<ApprovalResponse> items) {

	}

	/**
	 * Contract schema {@code Approval}. Checker fields are left out while pending. {@code status} is
	 * the enum itself, so its JSON value is the constant's name and the derived OpenAPI document lists
	 * the contract's enum values.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ApprovalResponse(UUID id, String action, String subjectType, UUID subjectId, String summary,
			String requiredPermission, ApprovalStatus status, UUID makerId, Instant requestedAt, @Nullable UUID checkerId,
			@Nullable Instant decidedAt, @Nullable String decisionReason) {

		static ApprovalResponse from(ApprovalView view) {
			return new ApprovalResponse(view.id(), view.action(), view.subjectType(), view.subjectId(), view.summary(),
					view.requiredPermission().code(), view.status(), view.makerId(), view.requestedAt(),
					view.checkerId(), view.decidedAt(), view.decisionReason());
		}

	}

}
