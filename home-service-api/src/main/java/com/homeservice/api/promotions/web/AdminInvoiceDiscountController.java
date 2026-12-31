package com.homeservice.api.promotions.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.promotions.PromotionAdminService;
import com.homeservice.api.promotions.web.PromotionsResponses.AdminInvoiceDiscountListResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/** An invoice's discounts in Admin (promotions.yaml listAdminInvoiceDiscounts). */
@RestController
class AdminInvoiceDiscountController {

	private final PromotionAdminService promotions;

	private final PromotionsCallers callers;

	private final CurrencyDefinitions currencies;

	AdminInvoiceDiscountController(PromotionAdminService promotions, PromotionsCallers callers,
			CurrencyDefinitions currencies) {
		this.promotions = promotions;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/admin/invoices/{invoiceId}/discounts")
	AdminInvoiceDiscountListResponse listAdminInvoiceDiscounts(@PathVariable UUID invoiceId) {
		this.callers.staff(PromotionsCallers.VIEW_PROMOTIONS, PromotionsCallers.VIEW_INVOICES);
		return AdminInvoiceDiscountListResponse.from(this.promotions.invoiceDiscounts(invoiceId), this.currencies);
	}

}
