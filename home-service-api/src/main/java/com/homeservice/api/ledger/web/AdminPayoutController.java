package com.homeservice.api.ledger.web;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.ledger.BankFile;
import com.homeservice.api.ledger.PayoutBatchService;
import com.homeservice.api.ledger.PayoutBatchStatus;
import com.homeservice.api.ledger.PayoutItemStatus;
import com.homeservice.api.ledger.PayoutMethodService;
import com.homeservice.api.ledger.web.PayoutRequests.AdminPayoutBankResultsInput;
import com.homeservice.api.ledger.web.PayoutRequests.AdminPayoutBatchCancellationInput;
import com.homeservice.api.ledger.web.PayoutRequests.AdminPayoutBatchDecisionInput;
import com.homeservice.api.ledger.web.PayoutRequests.AdminPayoutBatchExportInput;
import com.homeservice.api.ledger.web.PayoutRequests.AdminPayoutBatchInput;
import com.homeservice.api.ledger.web.PayoutResponses.AdminPayoutBatchListResponse;
import com.homeservice.api.ledger.web.PayoutResponses.AdminPayoutBatchResponse;
import com.homeservice.api.ledger.web.PayoutResponses.AdminPayoutItemListResponse;
import com.homeservice.api.ledger.web.PayoutResponses.PayoutMethodListResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Payout batches and providers' payout methods in Admin (ledger.yaml
 * {@code /api/v1/admin/payout-batches} and {@code /api/v1/admin/providers/{providerId}/payout-methods}),
 * in the market named by {@code X-Market}, with the permissions each operation names. Every
 * operation that returns a batch, item or method also needs {@code ledger.view-payouts}.
 */
@RestController
class AdminPayoutController {

	private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

	private final PayoutBatchService batches;

	private final PayoutMethodService methods;

	private final LedgerCallers callers;

	private final CurrencyDefinitions currencies;

	AdminPayoutController(PayoutBatchService batches, PayoutMethodService methods, LedgerCallers callers,
			CurrencyDefinitions currencies) {
		this.batches = batches;
		this.methods = methods;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/admin/payout-batches")
	AdminPayoutBatchListResponse listAdminPayoutBatches(
			@RequestParam(required = false) @Nullable List<PayoutBatchStatus> status,
			@RequestParam(required = false) @Pattern(regexp = PayoutRequests.SETTING_CODE) @Nullable String channelCode,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		this.callers.staff(LedgerCallers.VIEW_PAYOUTS);
		return AdminPayoutBatchListResponse.from(this.batches.list((status != null) ? status : List.of(), channelCode,
				cursor, LedgerCallers.limit(limit)), this.currencies);
	}

	@PostMapping("/api/v1/admin/payout-batches")
	@ResponseStatus(HttpStatus.CREATED)
	AdminPayoutBatchResponse createAdminPayoutBatch(
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody AdminPayoutBatchInput body) {
		UUID staff = this.callers.staff(LedgerCallers.CREATE_PAYOUT_BATCHES, LedgerCallers.VIEW_PAYOUTS);
		String key = PayoutIdempotencyKeys.require(idempotencyKey);
		return AdminPayoutBatchResponse.from(this.batches.create(staff, key, body.channelCode(), body.periodEnd()),
				this.currencies);
	}

	@GetMapping("/api/v1/admin/payout-batches/{batchId}")
	AdminPayoutBatchResponse getAdminPayoutBatch(@PathVariable UUID batchId) {
		this.callers.staff(LedgerCallers.VIEW_PAYOUTS);
		return AdminPayoutBatchResponse.from(this.batches.get(batchId), this.currencies);
	}

	@GetMapping("/api/v1/admin/payout-batches/{batchId}/items")
	AdminPayoutItemListResponse listAdminPayoutBatchItems(@PathVariable UUID batchId,
			@RequestParam(required = false) @Nullable List<PayoutItemStatus> status,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		this.callers.staff(LedgerCallers.VIEW_PAYOUTS);
		return AdminPayoutItemListResponse.from(this.batches.items(batchId, (status != null) ? status : List.of(),
				cursor, LedgerCallers.limit(limit)), this.currencies);
	}

	@PostMapping("/api/v1/admin/payout-batches/{batchId}/decision")
	AdminPayoutBatchResponse decideAdminPayoutBatch(@PathVariable UUID batchId,
			@Valid @RequestBody AdminPayoutBatchDecisionInput body) {
		UUID staff = this.callers.staff(LedgerCallers.APPROVE_PAYOUT_BATCHES, LedgerCallers.VIEW_PAYOUTS);
		return AdminPayoutBatchResponse.from(this.batches.decide(batchId, body.lockVersion(),
				body.decision() == LedgerRequests.Decision.APPROVE, body.note(), staff), this.currencies);
	}

	@PostMapping("/api/v1/admin/payout-batches/{batchId}/cancellation")
	AdminPayoutBatchResponse cancelAdminPayoutBatch(@PathVariable UUID batchId,
			@Valid @RequestBody AdminPayoutBatchCancellationInput body) {
		UUID staff = this.callers.staff(LedgerCallers.PAY_PAYOUT_BATCHES, LedgerCallers.VIEW_PAYOUTS);
		return AdminPayoutBatchResponse.from(this.batches.cancel(batchId, body.lockVersion(), body.note(), staff),
				this.currencies);
	}

	/** The file holds full account numbers: never cached, never sniffed, never stored by the API. */
	@PostMapping("/api/v1/admin/payout-batches/{batchId}/bank-file")
	ResponseEntity<String> exportAdminPayoutBatchBankFile(@PathVariable UUID batchId,
			@Valid @RequestBody AdminPayoutBatchExportInput body) {
		UUID staff = this.callers.staff(LedgerCallers.PAY_PAYOUT_BATCHES, LedgerCallers.VIEW_PAYOUTS);
		BankFile file = this.batches.export(batchId, body.lockVersion(), staff);
		return ResponseEntity.ok()
			.contentType(CSV)
			.cacheControl(CacheControl.noStore())
			.header("X-Content-Type-Options", "nosniff")
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(file.fileName()).build().toString())
			.body(file.content());
	}

	@PostMapping("/api/v1/admin/payout-batches/{batchId}/bank-results")
	AdminPayoutBatchResponse uploadAdminPayoutBatchBankResults(@PathVariable UUID batchId,
			@Valid @RequestBody AdminPayoutBankResultsInput body) {
		UUID staff = this.callers.staff(LedgerCallers.PAY_PAYOUT_BATCHES, LedgerCallers.VIEW_PAYOUTS);
		return AdminPayoutBatchResponse.from(
				this.batches.uploadResults(batchId, body.lockVersion(), body.content(), staff), this.currencies);
	}

	@GetMapping("/api/v1/admin/providers/{providerId}/payout-methods")
	PayoutMethodListResponse listAdminProviderPayoutMethods(@PathVariable UUID providerId,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		this.callers.staff(LedgerCallers.VIEW_PAYOUTS);
		return PayoutMethodListResponse.from(this.methods.methodsOf(providerId, cursor, LedgerCallers.limit(limit)));
	}

}
