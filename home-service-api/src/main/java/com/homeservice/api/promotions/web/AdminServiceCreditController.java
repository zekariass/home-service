package com.homeservice.api.promotions.web;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.promotions.PromotionTerms;
import com.homeservice.api.promotions.ServiceCreditAdminService;
import com.homeservice.api.promotions.ServiceCredits;
import com.homeservice.api.promotions.web.PromotionsRequests.AdminDecisionInput;
import com.homeservice.api.promotions.web.PromotionsRequests.AdminServiceCreditGrantInput;
import com.homeservice.api.promotions.web.PromotionsRequests.AdminServiceCreditRevocationInput;
import com.homeservice.api.promotions.web.PromotionsResponses.AdminServiceCreditGrantResponse;
import com.homeservice.api.promotions.web.PromotionsResponses.AdminServiceCreditsResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.statemachine.Actor;

import tools.jackson.databind.json.JsonMapper;

/**
 * A customer's service credit in Admin (promotions.yaml getAdminCustomerServiceCredits,
 * createAdminServiceCreditGrant, decideAdminServiceCreditGrant, revokeAdminServiceCreditGrant), in
 * the market named by {@code X-Market}, with each operation's permissions.
 */
@RestController
class AdminServiceCreditController {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ServiceCredits credits;

	private final ServiceCreditAdminService admin;

	private final PromotionsCallers callers;

	private final CurrencyDefinitions currencies;

	AdminServiceCreditController(ServiceCredits credits, ServiceCreditAdminService admin, PromotionsCallers callers,
			CurrencyDefinitions currencies) {
		this.credits = credits;
		this.admin = admin;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/admin/customers/{customerId}/service-credits")
	AdminServiceCreditsResponse getAdminCustomerServiceCredits(@PathVariable UUID customerId) {
		this.callers.staff(PromotionsCallers.VIEW_SERVICE_CREDITS);
		return AdminServiceCreditsResponse.from(this.credits.forStaff(customerId), this.currencies);
	}

	@PostMapping("/api/v1/admin/customers/{customerId}/service-credit-grants")
	@ResponseStatus(HttpStatus.CREATED)
	AdminServiceCreditGrantResponse createAdminServiceCreditGrant(@PathVariable UUID customerId,
			@RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody AdminServiceCreditGrantInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.GRANT_SERVICE_CREDITS, PromotionsCallers.VIEW_SERVICE_CREDITS);
		String key = PromotionsCallers.idempotencyKey(idempotencyKey);
		String request = "POST /api/v1/admin/customers/" + customerId + "/service-credit-grants\n"
				+ JSON.writeValueAsString(body);
		return AdminServiceCreditGrantResponse.from(this.admin.grantGoodwill(customerId,
				PromotionTerms.asSent(body.amount()), body.reason(), body.note(), actor, key, request), this.currencies);
	}

	@PostMapping("/api/v1/admin/service-credit-grants/{grantId}/decision")
	AdminServiceCreditGrantResponse decideAdminServiceCreditGrant(@PathVariable UUID grantId,
			@Valid @RequestBody AdminDecisionInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.APPROVE_SERVICE_CREDITS,
				PromotionsCallers.VIEW_SERVICE_CREDITS);
		// AdminDecisionInput: a note is required to REJECT; the operation answers 400 for it.
		if (body.decision() == PromotionsRequests.Decision.REJECT && body.note() == null) {
			throw new PromotionsBadRequestException("A rejection needs a note");
		}
		return AdminServiceCreditGrantResponse.from(this.admin.decide(grantId, body.lockVersion(),
				body.decision() == PromotionsRequests.Decision.APPROVE, body.note(), actor), this.currencies);
	}

	@PostMapping("/api/v1/admin/service-credit-grants/{grantId}/revocation")
	AdminServiceCreditGrantResponse revokeAdminServiceCreditGrant(@PathVariable UUID grantId,
			@Valid @RequestBody AdminServiceCreditRevocationInput body) {
		Actor actor = this.callers.staff(PromotionsCallers.GRANT_SERVICE_CREDITS, PromotionsCallers.VIEW_SERVICE_CREDITS);
		return AdminServiceCreditGrantResponse.from(
				this.admin.revoke(grantId, body.lockVersion(), body.reason(), body.note(), actor), this.currencies);
	}

}
