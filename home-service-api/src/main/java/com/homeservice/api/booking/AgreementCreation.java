package com.homeservice.api.booking;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.homeservice.api.billing.BillingRefusedException;
import com.homeservice.api.billing.BillingService;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceNumberingNotConfiguredException;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.booking.persistence.OfferVersionEntity;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.pricing.PricingService;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.InvalidJobDetailsException;
import com.homeservice.api.scheduling.agreement.InvalidServiceLocationException;
import com.homeservice.api.scheduling.agreement.NewAgreement;
import com.homeservice.api.scheduling.agreement.NewJobDetails;
import com.homeservice.api.scheduling.agreement.NewServiceLocation;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.scheduling.policy.PolicyVersion;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Turns an accepted offer version into its agreement (scheduling) and first invoice (billing),
 * through their published services only, in the caller's transaction (Design §4.3, §6.2).
 * <p>
 * Scheduling makes the agreement idempotent per offer, and billing the schedule per agreement, so
 * a repeated call for one accepted version returns the same agreement and invoice. Booking calls
 * this once per acceptance, behind the request's row lock (see {@code OfferService.accept}).
 * <p>
 * The terms passed are the version's: its agreement kind, schedule, time zone (the city's) and the
 * total of its price snapshot, the request's address with its coverage zone (P1.SL), and the job
 * details (P1.SL2): the service and variant codes and the customer's notes (scheduling adds the
 * risk tier). This is the one place they are passed from.
 */
@Component
class AgreementCreation {

	private final AgreementService agreements;

	private final BillingService billing;

	private final InvoiceService invoices;

	private final PricingService pricing;

	private final Clock clock;

	AgreementCreation(AgreementService agreements, BillingService billing, InvoiceService invoices,
			PricingService pricing, Clock clock) {
		this.agreements = agreements;
		this.billing = billing;
		this.invoices = invoices;
		this.pricing = pricing;
		this.clock = clock;
	}

	/** The conflict reason when the catalogue no longer offers the service or variant (P1.SL2). */
	static final String SERVICE_NOT_OFFERED = "service-not-offered";

	/** The agreement and the first invoice created for an accepted version. */
	record Created(AgreementView agreement, InvoiceView invoice) {

	}

	/**
	 * The policy key of a service variant: the key its policies are configured under.
	 * <p>
	 * OPEN-QUESTION (P1.A1, Q-A1-1, https://github.com/zekariass/home-service/issues/72): the catalogue has no policy key per variant
	 * yet. Placeholder: {@code <serviceCode>.<variantCode>}, the form of the contract's example
	 * ({@code house-cleaning.deep}). A market without policies for the key gets an agreement
	 * without them, which then refuses the changes that need one (scheduling, P0.22).
	 */
	static String policyKey(String serviceCode, String variantCode) {
		return serviceCode + "." + variantCode;
	}

	/**
	 * Creates the agreement and first invoice of an accepted version.
	 * @param acceptedAt when the customer accepted it
	 * @throws BookingStateConflictException if the request has no resolved service location, its
	 * location is no longer valid, the one-time visit no longer starts in the future, the
	 * agreement does not hold the policy versions the offer showed, or billing refuses it
	 * @throws BookingUnavailableException if the market has no invoice number series
	 */
	Created create(RequestEntity request, OfferVersionEntity version, Actor acceptedBy, String source,
			Instant acceptedAt) {
		Map<String, String> address = request.getServiceAddress();
		UUID zoneId = request.getZoneId();
		if (address == null || zoneId == null) {
			// Q3 (P1.SL): an agreement needs a service location with a resolved coverage zone.
			throw new BookingStateConflictException("The request has no service location that can be agreed.",
					"service-location missing");
		}
		if (version.getSchedule() instanceof ScheduleRule.OneTime oneTime
				&& !startsAfter(oneTime, version.getTimeZone(), acceptedAt)) {
			throw new BookingStateConflictException("The visit no longer starts in the future.",
					"schedule in-the-past");
		}
		Money price = this.pricing.getSnapshot(version.getPriceSnapshotId()).quote().total();
		// OPEN-QUESTION (P1.A0-C, Q14, https://github.com/zekariass/home-service/issues/72): who the
		// recipient of a request for someone else is in scheduling (a customer account, or a contact)
		// is not settled. Placeholder: the payer.
		// OPEN-QUESTION (P1.A0-C, Q9, https://github.com/zekariass/home-service/issues/72): the agreed price of a recurring plan or placement (per
		// visit, per cycle or per month) is not settled. Placeholder: the snapshot's total.
		// OPEN-QUESTION (P1.SL2, Q3, https://github.com/zekariass/home-service/issues/72): booking
		// holds no first name of the recipient as a field of its own (a contact has a full name,
		// Q14, and the customer's profile is the customer module's), and never derives one.
		// Placeholder: none; the job card shows no first name.
		NewJobDetails job = new NewJobDetails(version.getServiceCode(), version.getVariantCode(), null,
				request.getCustomerNotes());
		NewAgreement terms = new NewAgreement(version.getOfferId(), version.getNumber(), version.getAgreementKind(),
				request.getCustomerId(), request.getCustomerId(), null,
				policyKey(version.getServiceCode(), version.getVariantCode()), version.getTimeZone(),
				version.getSchedule(), price, null, new NewServiceLocation(address, zoneId), job);
		AgreementView agreement = agreed(() -> this.agreements.createFromAcceptedOffer(terms, acceptedBy, source),
				version.getSchedule(), version.getTimeZone(), this.clock);
		requireOfferedPolicies(agreement, version.getPolicies());
		billed(() -> this.billing.startBilling(agreement.id(), source));
		InvoiceView first = this.invoices.findByAgreement(agreement.id()).stream()
			.min(Comparator.comparing((InvoiceView invoice) -> invoice.periodNumber() == null ? Integer.MAX_VALUE
					: invoice.periodNumber()).thenComparing(InvoiceView::id))
			.orElseThrow(() -> new IllegalStateException("Billing issued no invoice for agreement " + agreement.id()));
		return new Created(agreement, first);
	}

	/**
	 * The agreement holds the policy versions in force when it is made; the customer accepted the
	 * ones the offer showed. If a policy changed in between, the terms differ, so acceptance is
	 * refused and staff send a revision with the new policies.
	 * <p>
	 * OPEN-QUESTION (P1.A1, Q-A1-2, https://github.com/zekariass/home-service/issues/72): scheduling
	 * cannot be given the offer's policy versions (it takes those in force now, P0.22 N3).
	 * Placeholder: refuse with 409 when they differ.
	 */
	private static void requireOfferedPolicies(AgreementView agreement, List<PolicyRef> offered) {
		Map<PolicyKind, PolicyVersion> held = new EnumMap<>(PolicyKind.class);
		held.putAll(agreement.policies());
		boolean same = held.size() == offered.size() && offered.stream().allMatch(ref -> {
			PolicyVersion version = held.get(ref.kind());
			return version != null && version.ref().key().equals(ref.key()) && version.ref().number() == ref.version()
					&& version.contentHash().equals(ref.contentHash());
		});
		if (!same) {
			throw new BookingStateConflictException(
					"The policies changed after the offer was sent. A revised offer is needed.",
					OfferService.POLICIES_CHANGED);
		}
	}

	/**
	 * Creates the agreement, with scheduling's refusals as booking's problems: a location that no
	 * longer fits, a service or variant that is no longer offered, and a one-time visit that
	 * started meanwhile (scheduling checks it again with its own reading of the clock), are 409
	 * conflicts, never a 500.
	 */
	static AgreementView agreed(Supplier<AgreementView> creation, ScheduleRule schedule, ZoneId zone, Clock clock) {
		try {
			return creation.get();
		}
		catch (InvalidServiceLocationException ex) {
			throw new BookingStateConflictException("The service address can no longer be agreed.",
					"service-location " + ex.reason());
		}
		catch (InvalidJobDetailsException ex) {
			// OPEN-QUESTION (P1.SL2, Q2, https://github.com/zekariass/home-service/issues/72): an
			// offer for a service or variant deactivated after it was sent is refused.
			throw new BookingStateConflictException("The service or variant is no longer offered.",
					SERVICE_NOT_OFFERED + " " + ex.reason());
		}
		catch (IllegalArgumentException ex) {
			if (schedule instanceof ScheduleRule.OneTime oneTime && !startsAfter(oneTime, zone, clock.instant())) {
				throw new BookingStateConflictException("The visit no longer starts in the future.",
						"schedule in-the-past");
			}
			throw ex;
		}
	}

	/**
	 * Starts billing, with its refusals as booking's problems: billing refusing the agreement is a
	 * 409 conflict ({@code billing <reason>}), and a market without an invoice number series is
	 * 503 (the market is not ready to take acceptances).
	 */
	static void billed(Runnable start) {
		try {
			start.run();
		}
		catch (BillingRefusedException ex) {
			throw new BookingStateConflictException("Billing cannot invoice this agreement.",
					"billing " + ex.reason().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'));
		}
		catch (InvoiceNumberingNotConfiguredException ex) {
			throw new BookingUnavailableException("Offers cannot be accepted in this market yet.");
		}
	}

	private static boolean startsAfter(ScheduleRule.OneTime visit, ZoneId zone, Instant at) {
		return visit.date().atTime(visit.startTime()).atZone(zone).toInstant().isAfter(at);
	}

}
