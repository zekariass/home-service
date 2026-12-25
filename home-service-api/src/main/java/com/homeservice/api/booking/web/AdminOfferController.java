package com.homeservice.api.booking.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.booking.OfferService;
import com.homeservice.api.booking.OfferView;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import jakarta.validation.Valid;

/** The offer builder in Admin: drafts, revisions, sending and withdrawal (contract booking.yaml). */
@RestController
class AdminOfferController {

	private final OfferService offers;

	private final BookingCallers callers;

	private final CurrencyDefinitions currencies;

	AdminOfferController(OfferService offers, BookingCallers callers, CurrencyDefinitions currencies) {
		this.offers = offers;
		this.callers = callers;
		this.currencies = currencies;
	}

	@GetMapping("/api/v1/admin/requests/{requestId}/offers")
	OfferResponses.AdminOfferList listAdminRequestOffers(@PathVariable UUID requestId) {
		return new OfferResponses.AdminOfferList(
				this.offers.listForStaff(this.callers.staff(BookingCallers.VIEW_REQUESTS), requestId)
					.stream()
					.map(this::response)
					.toList());
	}

	@PostMapping("/api/v1/admin/requests/{requestId}/offers")
	@ResponseStatus(HttpStatus.CREATED)
	OfferResponses.AdminOffer createOffer(@PathVariable UUID requestId,
			@Valid @RequestBody BookingRequests.OfferDraftInput body) {
		return response(
				this.offers.create(this.callers.staff(BookingCallers.MANAGE_OFFERS), requestId, body.toDraft()));
	}

	@GetMapping("/api/v1/admin/offers/{offerId}")
	OfferResponses.AdminOffer getAdminOffer(@PathVariable UUID offerId) {
		return response(this.offers.getForStaff(this.callers.staff(BookingCallers.VIEW_REQUESTS), offerId));
	}

	@PutMapping("/api/v1/admin/offers/{offerId}/draft")
	OfferResponses.AdminOffer updateOfferDraft(@PathVariable UUID offerId,
			@Valid @RequestBody BookingRequests.OfferDraftUpdate body) {
		return response(this.offers.updateDraft(this.callers.staff(BookingCallers.MANAGE_OFFERS), offerId,
				body.lockVersion(), body.offerVersion(), body.toDraft()));
	}

	@PostMapping("/api/v1/admin/offers/{offerId}/revisions")
	@ResponseStatus(HttpStatus.CREATED)
	OfferResponses.AdminOffer reviseOffer(@PathVariable UUID offerId,
			@Valid @RequestBody BookingRequests.ReviseOfferInput body) {
		return response(this.offers.revise(this.callers.staff(BookingCallers.MANAGE_OFFERS), offerId,
				body.lockVersion(), body.fromVersion()));
	}

	@PostMapping("/api/v1/admin/offers/{offerId}/sending")
	OfferResponses.AdminOffer sendOffer(@PathVariable UUID offerId,
			@Valid @RequestBody BookingRequests.AdminOfferVersionInput body) {
		return response(this.offers.send(this.callers.staff(BookingCallers.MANAGE_OFFERS), offerId,
				body.lockVersion(), body.offerVersion()));
	}

	@PostMapping("/api/v1/admin/offers/{offerId}/withdrawal")
	OfferResponses.AdminOffer withdrawOffer(@PathVariable UUID offerId,
			@Valid @RequestBody BookingRequests.OfferWithdrawalInput body) {
		return response(this.offers.withdraw(this.callers.staff(BookingCallers.MANAGE_OFFERS), offerId,
				body.lockVersion(), body.offerVersion(), body.reason(), body.messageToCustomer()));
	}

	private OfferResponses.AdminOffer response(OfferView offer) {
		return OfferResponses.AdminOffer.from(offer, OfferResponses.money(this.currencies));
	}

}
