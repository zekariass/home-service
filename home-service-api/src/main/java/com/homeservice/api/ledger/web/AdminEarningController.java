package com.homeservice.api.ledger.web;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.ledger.EarningAdminService;
import com.homeservice.api.ledger.EarningStatus;
import com.homeservice.api.ledger.ProviderEarningsService;
import com.homeservice.api.ledger.web.LedgerRequests.AdminEarningHoldInput;
import com.homeservice.api.ledger.web.LedgerRequests.AdminEarningHoldReleaseInput;
import com.homeservice.api.ledger.web.LedgerRequests.AdminEarningReversalDecisionInput;
import com.homeservice.api.ledger.web.LedgerRequests.AdminEarningReversalInput;
import com.homeservice.api.ledger.web.LedgerResponses.AdminEarningListResponse;
import com.homeservice.api.ledger.web.LedgerResponses.AdminEarningResponse;
import com.homeservice.api.ledger.web.LedgerResponses.PayStatementListResponse;
import com.homeservice.api.ledger.web.LedgerResponses.PayStatementResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Earnings and pay statements in Admin (ledger.yaml {@code /api/v1/admin/earnings} and
 * {@code /api/v1/admin/providers/{providerId}/pay-statements}), in the market named by
 * {@code X-Market}, with the permissions each operation names.
 */
@RestController
class AdminEarningController {

	private final EarningAdminService admin;

	private final ProviderEarningsService statements;

	private final LedgerCallers callers;

	private final CurrencyDefinitions currencies;

	AdminEarningController(EarningAdminService admin, ProviderEarningsService statements, LedgerCallers callers,
			CurrencyDefinitions currencies) {
		this.admin = admin;
		this.statements = statements;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/admin/earnings")
	AdminEarningListResponse listAdminEarnings(@RequestParam(required = false) @Nullable UUID providerId,
			@RequestParam(required = false) @Nullable UUID occurrenceId,
			@RequestParam(required = false) @Nullable List<EarningStatus> status,
			@RequestParam(required = false) @Nullable Boolean onHold,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		this.callers.staff(LedgerCallers.VIEW_EARNINGS);
		return AdminEarningListResponse.from(this.admin.list(providerId, occurrenceId,
				(status != null) ? status : List.of(), onHold, cursor, LedgerCallers.limit(limit)), this.currencies);
	}

	@GetMapping("/api/v1/admin/earnings/{earningId}")
	AdminEarningResponse getAdminEarning(@PathVariable UUID earningId) {
		this.callers.staff(LedgerCallers.VIEW_EARNINGS);
		return AdminEarningResponse.from(this.admin.get(earningId), this.currencies);
	}

	@PostMapping("/api/v1/admin/earnings/{earningId}/hold")
	AdminEarningResponse holdAdminEarning(@PathVariable UUID earningId, @Valid @RequestBody AdminEarningHoldInput body) {
		UUID staff = this.callers.staff(LedgerCallers.HOLD_EARNINGS, LedgerCallers.VIEW_EARNINGS);
		return AdminEarningResponse.from(this.admin.hold(earningId, body.lockVersion(), body.reason(), staff),
				this.currencies);
	}

	@PostMapping("/api/v1/admin/earnings/{earningId}/hold/release")
	AdminEarningResponse releaseAdminEarningHold(@PathVariable UUID earningId,
			@Valid @RequestBody AdminEarningHoldReleaseInput body) {
		UUID staff = this.callers.staff(LedgerCallers.HOLD_EARNINGS, LedgerCallers.VIEW_EARNINGS);
		return AdminEarningResponse.from(this.admin.releaseHold(earningId, body.lockVersion(), body.note(), staff),
				this.currencies);
	}

	@PostMapping("/api/v1/admin/earnings/{earningId}/reversal")
	AdminEarningResponse requestAdminEarningReversal(@PathVariable UUID earningId,
			@Valid @RequestBody AdminEarningReversalInput body) {
		UUID staff = this.callers.staff(LedgerCallers.REVERSE_EARNINGS, LedgerCallers.VIEW_EARNINGS);
		return AdminEarningResponse.from(
				this.admin.requestReversal(earningId, body.lockVersion(), body.reason(), staff), this.currencies);
	}

	@PostMapping("/api/v1/admin/earnings/{earningId}/reversal/decision")
	AdminEarningResponse decideAdminEarningReversal(@PathVariable UUID earningId,
			@Valid @RequestBody AdminEarningReversalDecisionInput body) {
		UUID staff = this.callers.staff(LedgerCallers.APPROVE_EARNING_REVERSALS, LedgerCallers.VIEW_EARNINGS);
		return AdminEarningResponse.from(this.admin.decideReversal(earningId, body.lockVersion(),
				body.decision() == LedgerRequests.Decision.APPROVE, body.note(), staff), this.currencies);
	}

	@GetMapping("/api/v1/admin/providers/{providerId}/pay-statements")
	PayStatementListResponse listAdminProviderPayStatements(@PathVariable UUID providerId,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		this.callers.staff(LedgerCallers.VIEW_EARNINGS);
		return PayStatementListResponse.from(
				this.statements.statementsOf(providerId, cursor, LedgerCallers.limit(limit)), this.currencies);
	}

	@GetMapping("/api/v1/admin/providers/{providerId}/pay-statements/{periodStart}")
	PayStatementResponse getAdminProviderPayStatement(@PathVariable UUID providerId,
			@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodStart) {
		this.callers.staff(LedgerCallers.VIEW_EARNINGS);
		return PayStatementResponse.from(this.statements.statementOf(providerId, periodStart), this.currencies);
	}

}
