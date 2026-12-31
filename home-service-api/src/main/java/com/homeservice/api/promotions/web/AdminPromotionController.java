package com.homeservice.api.promotions.web;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.promotions.PromotionAdminService;
import com.homeservice.api.promotions.PromotionInvalidInputException;
import com.homeservice.api.promotions.PromotionKind;
import com.homeservice.api.promotions.PromotionStatus;
import com.homeservice.api.promotions.web.PromotionsRequests.AdminDecisionInput;
import com.homeservice.api.promotions.web.PromotionsRequests.AdminPromotionInput;
import com.homeservice.api.promotions.web.PromotionsRequests.AdminPromotionTransitionInput;
import com.homeservice.api.promotions.web.PromotionsRequests.AdminPromotionUpdateInput;
import com.homeservice.api.promotions.web.PromotionsResponses.AdminInvoiceDiscountPageResponse;
import com.homeservice.api.promotions.web.PromotionsResponses.AdminPromotionPageResponse;
import com.homeservice.api.promotions.web.PromotionsResponses.AdminPromotionResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.statemachine.Actor;

import tools.jackson.databind.json.JsonMapper;

/**
 * Promotions in Admin (promotions.yaml {@code /api/v1/admin/promotions}), in the market named by
 * {@code X-Market}, with the permissions each operation names.
 */
@RestController
@RequestMapping("/api/v1/admin/promotions")
class AdminPromotionController {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final PromotionAdminService promotions;

	private final PromotionsCallers callers;

	private final CurrencyDefinitions currencies;

	AdminPromotionController(PromotionAdminService promotions, PromotionsCallers callers,
			CurrencyDefinitions currencies) {
		this.promotions = promotions;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping
	AdminPromotionPageResponse listAdminPromotions(@RequestParam(required = false) @Nullable PromotionStatus status,
			@RequestParam(required = false) @Nullable PromotionKind kind,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		this.callers.staff(PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionPageResponse
			.from(this.promotions.list(status, kind, cursor, PromotionsCallers.limit(limit)), this.currencies);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	AdminPromotionResponse createAdminPromotion(@RequestHeader("Idempotency-Key") String idempotencyKey,
			@Valid @RequestBody AdminPromotionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.MANAGE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		String key = PromotionsCallers.idempotencyKey(idempotencyKey);
		String request = "POST /api/v1/admin/promotions\n" + JSON.writeValueAsString(body);
		try {
			return AdminPromotionResponse
				.from(this.promotions.create(body.kind(), body.toTerms(), actor, key, request), this.currencies);
		}
		catch (DataIntegrityViolationException ex) {
			// A concurrent request took the code first: answer as the code check does.
			if (body.code() != null && this.promotions.findIdByCode(body.code()).isPresent()) {
				throw new PromotionInvalidInputException("/code", PromotionInvalidInputException.CODE_TAKEN);
			}
			throw ex;
		}
	}

	@GetMapping("/{promotionId}")
	AdminPromotionResponse getAdminPromotion(@PathVariable UUID promotionId) {
		this.callers.staff(PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.get(promotionId), this.currencies);
	}

	@PutMapping("/{promotionId}")
	AdminPromotionResponse updateAdminPromotion(@PathVariable UUID promotionId,
			@Valid @RequestBody AdminPromotionUpdateInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.MANAGE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.update(promotionId, body.lockVersion(), body.toTerms(), actor),
				this.currencies);
	}

	@PostMapping("/{promotionId}/submission")
	AdminPromotionResponse submitAdminPromotion(@PathVariable UUID promotionId,
			@Valid @RequestBody AdminPromotionTransitionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.MANAGE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.submit(promotionId, body.lockVersion(), body.note(), actor),
				this.currencies);
	}

	@PostMapping("/{promotionId}/withdrawal")
	AdminPromotionResponse withdrawAdminPromotion(@PathVariable UUID promotionId,
			@Valid @RequestBody AdminPromotionTransitionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.MANAGE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.withdraw(promotionId, body.lockVersion(), body.note(), actor),
				this.currencies);
	}

	@PostMapping("/{promotionId}/decision")
	AdminPromotionResponse decideAdminPromotion(@PathVariable UUID promotionId,
			@Valid @RequestBody AdminDecisionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.APPROVE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.decide(promotionId, body.lockVersion(),
				body.decision() == PromotionsRequests.Decision.APPROVE, body.note(), actor), this.currencies);
	}

	@PostMapping("/{promotionId}/pause")
	AdminPromotionResponse pauseAdminPromotion(@PathVariable UUID promotionId,
			@Valid @RequestBody AdminPromotionTransitionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.MANAGE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.pause(promotionId, body.lockVersion(), body.note(), actor),
				this.currencies);
	}

	@PostMapping("/{promotionId}/resumption")
	AdminPromotionResponse resumeAdminPromotion(@PathVariable UUID promotionId,
			@Valid @RequestBody AdminPromotionTransitionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.MANAGE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.resume(promotionId, body.lockVersion(), body.note(), actor),
				this.currencies);
	}

	@PostMapping("/{promotionId}/ending")
	AdminPromotionResponse endAdminPromotion(@PathVariable UUID promotionId,
			@Valid @RequestBody AdminPromotionTransitionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.MANAGE_PROMOTIONS, PromotionsCallers.VIEW_PROMOTIONS);
		return AdminPromotionResponse.from(this.promotions.end(promotionId, body.lockVersion(), body.note(), actor),
				this.currencies);
	}

	@GetMapping("/{promotionId}/redemptions")
	AdminInvoiceDiscountPageResponse listAdminPromotionRedemptions(@PathVariable UUID promotionId,
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor) {
		this.callers.staff(PromotionsCallers.VIEW_PROMOTIONS);
		return AdminInvoiceDiscountPageResponse
			.from(this.promotions.redemptions(promotionId, cursor, PromotionsCallers.limit(limit)), this.currencies);
	}

}
