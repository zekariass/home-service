package com.homeservice.api.ledger.web;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.ledger.NewPayoutMethod;
import com.homeservice.api.ledger.PayoutBatchService;
import com.homeservice.api.ledger.PayoutItemStatus;
import com.homeservice.api.ledger.PayoutMethodService;
import com.homeservice.api.ledger.web.PayoutRequests.PayoutMethodInput;
import com.homeservice.api.ledger.web.PayoutResponses.MyPayoutListResponse;
import com.homeservice.api.ledger.web.PayoutResponses.PayoutChannelListResponse;
import com.homeservice.api.ledger.web.PayoutResponses.PayoutMethodListResponse;
import com.homeservice.api.ledger.web.PayoutResponses.PayoutMethodResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * The signed-in provider's payout channels, payout methods and payouts (ledger.yaml
 * {@code /api/v1/provider/payout-*} and {@code /api/v1/provider/payouts}), in the market named by
 * {@code X-Market}. Adding a payout method needs a fresh step-up (Design §15.10).
 */
@RestController
class ProviderPayoutController {

	private final PayoutMethodService methods;

	private final PayoutBatchService batches;

	private final LedgerCallers callers;

	private final CurrencyDefinitions currencies;

	ProviderPayoutController(PayoutMethodService methods, PayoutBatchService batches, LedgerCallers callers,
			CurrencyDefinitions currencies) {
		this.methods = methods;
		this.batches = batches;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/provider/payout-channels")
	PayoutChannelListResponse listMyPayoutChannels() {
		this.callers.provider();
		return PayoutChannelListResponse.from(this.methods.channels());
	}

	@GetMapping("/api/v1/provider/payout-methods")
	PayoutMethodListResponse listMyPayoutMethods(
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		UUID accountId = this.callers.provider();
		return PayoutMethodListResponse.from(this.methods.myMethods(accountId, cursor, LedgerCallers.limit(limit)));
	}

	@PostMapping("/api/v1/provider/payout-methods")
	@ResponseStatus(HttpStatus.CREATED)
	PayoutMethodResponse addMyPayoutMethod(
			@RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
			@Valid @RequestBody PayoutMethodInput body) {
		UUID accountId = this.callers.providerWithFreshStepUp();
		String key = PayoutIdempotencyKeys.require(idempotencyKey);
		return PayoutMethodResponse.from(this.methods.addMyMethod(accountId, key,
				new NewPayoutMethod(body.channelCode(), body.institutionCode(), body.accountName(), body.accountNumber())));
	}

	@GetMapping("/api/v1/provider/payouts")
	MyPayoutListResponse listMyPayouts(@RequestParam(required = false) @Nullable List<PayoutItemStatus> status,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit) {
		UUID accountId = this.callers.provider();
		return MyPayoutListResponse.from(this.batches.myPayouts(accountId, (status != null) ? status : List.of(),
				cursor, LedgerCallers.limit(limit)), this.currencies);
	}

}
