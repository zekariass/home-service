package com.homeservice.api.promotions.web;

import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.promotions.ServiceCredits;
import com.homeservice.api.promotions.web.PromotionsResponses.MyServiceCreditsResponse;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The signed-in customer's service credit (promotions.yaml getMyServiceCredits), in the market of
 * their token; staff and provider tokens are 403. Sent with {@code Cache-Control: no-store}. Credit
 * is never cash: there is no way to withdraw it.
 */
@RestController
class MyServiceCreditController {

	private final ServiceCredits credits;

	private final CurrencyDefinitions currencies;

	MyServiceCreditController(ServiceCredits credits, CurrencyDefinitions currencies) {
		this.credits = credits;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/customer/service-credits")
	MyServiceCreditsResponse getMyServiceCredits(HttpServletResponse response) {
		UUID customer = PromotionsCallers.customer();
		return PromotionsCallers.noStore(response,
				MyServiceCreditsResponse.from(this.credits.forCustomer(customer), this.currencies));
	}

}
