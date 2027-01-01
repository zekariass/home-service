package com.homeservice.api.ledger.web;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.ledger.EarningStatus;
import com.homeservice.api.ledger.ProviderEarningsService;
import com.homeservice.api.ledger.web.LedgerResponses.EarningBalanceListResponse;
import com.homeservice.api.ledger.web.LedgerResponses.MyEarningListResponse;
import com.homeservice.api.ledger.web.LedgerResponses.MyEarningResponse;
import com.homeservice.api.ledger.web.LedgerResponses.PayStatementListResponse;
import com.homeservice.api.ledger.web.LedgerResponses.PayStatementResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The signed-in provider's earnings, balances and pay statements (ledger.yaml
 * {@code /api/v1/provider/...}): their own records only, in the market their token names.
 */
@RestController
class ProviderEarningController {

	private final ProviderEarningsService earnings;

	private final LedgerCallers callers;

	private final CurrencyDefinitions currencies;

	ProviderEarningController(ProviderEarningsService earnings, LedgerCallers callers, CurrencyDefinitions currencies) {
		this.earnings = earnings;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/provider/earnings")
	MyEarningListResponse listMyEarnings(@RequestParam(required = false) @Nullable List<EarningStatus> status,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		UUID account = this.callers.provider();
		return MyEarningListResponse.from(this.earnings.myEarnings(account, (status != null) ? status : List.of(),
				cursor, LedgerCallers.limit(limit)), this.currencies);
	}

	@GetMapping("/api/v1/provider/earnings/{earningId}")
	MyEarningResponse getMyEarning(@PathVariable UUID earningId) {
		UUID account = this.callers.provider();
		return MyEarningResponse.from(this.earnings.myEarning(account, earningId), this.currencies);
	}

	@GetMapping("/api/v1/provider/earning-balances")
	EarningBalanceListResponse getMyEarningBalances() {
		UUID account = this.callers.provider();
		return EarningBalanceListResponse.from(this.earnings.myBalances(account), this.currencies);
	}

	@GetMapping("/api/v1/provider/pay-statements")
	PayStatementListResponse listMyPayStatements(
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		UUID account = this.callers.provider();
		return PayStatementListResponse.from(this.earnings.myStatements(account, cursor, LedgerCallers.limit(limit)),
				this.currencies);
	}

	@GetMapping("/api/v1/provider/pay-statements/{periodStart}")
	PayStatementResponse getMyPayStatement(
			@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodStart) {
		UUID account = this.callers.provider();
		return PayStatementResponse.from(this.earnings.myStatement(account, periodStart), this.currencies);
	}

}
