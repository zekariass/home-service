package com.homeservice.api.promotions.web;

import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.promotions.CheckoutDiscountService;
import com.homeservice.api.promotions.PromotionTerms;
import com.homeservice.api.promotions.web.PromotionsRequests.PromotionCodeInput;
import com.homeservice.api.promotions.web.PromotionsRequests.ServiceCreditUseInput;
import com.homeservice.api.promotions.web.PromotionsResponses.InvoiceDiscountsResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The checkout's discount panel for the invoice's payer (promotions.yaml
 * {@code /api/v1/invoices/{invoiceId}/discounts}). Customers only, in the market of their token;
 * another customer's invoice, or a draft, is 404. Sent with {@code Cache-Control: no-store}.
 */
@RestController
@RequestMapping("/api/v1/invoices/{invoiceId}/discounts")
class MyInvoiceDiscountController {

	private final CheckoutDiscountService discounts;

	private final CurrencyDefinitions currencies;

	MyInvoiceDiscountController(CheckoutDiscountService discounts, CurrencyDefinitions currencies) {
		this.discounts = discounts;
		this.currencies = currencies;
	}

	@GetMapping
	InvoiceDiscountsResponse listMyInvoiceDiscounts(@PathVariable UUID invoiceId, HttpServletResponse response) {
		UUID customer = PromotionsCallers.customer();
		return PromotionsCallers.noStore(response,
				InvoiceDiscountsResponse.from(this.discounts.panel(invoiceId, customer), this.currencies));
	}

	/** 201 when a hold was created, 200 when the code was already held or applied (a retry). */
	@PostMapping("/promotion-code")
	@ResponseStatus(HttpStatus.CREATED)
	@AlsoAnswers(HttpStatus.OK)
	ResponseEntity<InvoiceDiscountsResponse> applyMyPromotionCode(@PathVariable UUID invoiceId,
			@Valid @RequestBody PromotionCodeInput body, HttpServletResponse response) {
		UUID customer = PromotionsCallers.customer();
		CheckoutDiscountService.AppliedCode applied = this.discounts.applyCode(invoiceId, customer, body.code());
		return ResponseEntity.status(applied.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.header("Cache-Control", "no-store")
			.body(InvoiceDiscountsResponse.from(applied.panel(), this.currencies));
	}

	/** 201 when a credit hold was created, 200 when the invoice's credit hold was recalculated. */
	@PostMapping("/service-credit")
	@ResponseStatus(HttpStatus.CREATED)
	@AlsoAnswers(HttpStatus.OK)
	ResponseEntity<InvoiceDiscountsResponse> applyMyServiceCredit(@PathVariable UUID invoiceId,
			@Valid @RequestBody ServiceCreditUseInput body, HttpServletResponse response) {
		UUID customer = PromotionsCallers.customer();
		CheckoutDiscountService.AppliedCode applied = this.discounts.applyCredit(invoiceId, customer,
				PromotionTerms.asSentOrNull(body.maximumAmount()));
		return ResponseEntity.status(applied.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.header("Cache-Control", "no-store")
			.body(InvoiceDiscountsResponse.from(applied.panel(), this.currencies));
	}

	@DeleteMapping("/{discountId}")
	InvoiceDiscountsResponse removeMyInvoiceDiscount(@PathVariable UUID invoiceId, @PathVariable UUID discountId,
			HttpServletResponse response) {
		UUID customer = PromotionsCallers.customer();
		return PromotionsCallers.noStore(response,
				InvoiceDiscountsResponse.from(this.discounts.remove(invoiceId, discountId, customer), this.currencies));
	}

}
