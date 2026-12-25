package com.homeservice.api.booking.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.booking.OfferAcceptanceView;
import com.homeservice.api.booking.OfferService;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import jakarta.validation.Valid;

/** A customer's offers: what they were sent, and their decision (contract booking.yaml). */
@RestController
class CustomerOfferController {

	private final OfferService offers;

	private final BookingCallers callers;

	private final CurrencyDefinitions currencies;

	CustomerOfferController(OfferService offers, BookingCallers callers, CurrencyDefinitions currencies) {
		this.offers = offers;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/requests/{requestId}/offers")
	OfferResponses.CustomerOfferList listMyRequestOffers(@PathVariable UUID requestId) {
		return new OfferResponses.CustomerOfferList(this.offers.listOwn(this.callers.customer(), requestId)
			.stream()
			.map(offer -> OfferResponses.CustomerOffer.from(offer, OfferResponses.money(this.currencies)))
			.toList());
	}

	@GetMapping("/api/v1/offers/{offerId}")
	OfferResponses.CustomerOffer getMyOffer(@PathVariable UUID offerId) {
		return OfferResponses.CustomerOffer.from(this.offers.getOwn(this.callers.customer(), offerId),
				OfferResponses.money(this.currencies));
	}

	/** 201 when this call accepted the version, 200 when it had been accepted already (a retry). */
	@PostMapping("/api/v1/offers/{offerId}/acceptance")
	@ResponseStatus(HttpStatus.CREATED)
	@AlsoAnswers(HttpStatus.OK)
	ResponseEntity<OfferResponses.OfferAcceptance> acceptOffer(@PathVariable UUID offerId,
			@Valid @RequestBody BookingRequests.OfferVersionInput body) {
		OfferAcceptanceView acceptance = this.offers.accept(this.callers.customer(), offerId, body.offerVersion());
		return ResponseEntity.status(acceptance.created() ? HttpStatus.CREATED : HttpStatus.OK)
			.body(OfferResponses.OfferAcceptance.from(acceptance, OfferResponses.money(this.currencies)));
	}

	@PostMapping("/api/v1/offers/{offerId}/rejection")
	OfferResponses.CustomerOffer rejectOffer(@PathVariable UUID offerId,
			@Valid @RequestBody BookingRequests.RejectionInput body) {
		return OfferResponses.CustomerOffer.from(
				this.offers.reject(this.callers.customer(), offerId, body.offerVersion(), body.reason()),
				OfferResponses.money(this.currencies));
	}

}
