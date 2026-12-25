package com.homeservice.api.scheduling.agreement;

import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.money.Money;

/**
 * An agreement to create from an accepted offer: what the booking module passes to
 * {@link AgreementService#createFromAcceptedOffer}.
 *
 * @param offerId the accepted offer; one agreement per offer
 * @param offerVersion the accepted version of the offer, from 1
 * @param kind one-time order, recurring plan or placement
 * @param payerCustomerId who pays
 * @param recipientCustomerId who receives the service (the payer, or for example a relative)
 * @param businessAccountId the business account, if any (Design §6.10)
 * @param policyKey the key the service's policies are configured under, usually the service
 * variant's code, for example {@code cleaning.deep}
 * @param serviceTimeZone the IANA time zone of the service location
 * @param schedule when the occurrences are: a {@link ScheduleRule.OneTime} for a one-time order,
 * a {@link ScheduleRule.Weekly} otherwise
 * @param agreedPrice the agreed price from the accepted offer: of one occurrence, or of one month
 * for a placement. Aligned to its currency's minor unit. Until the pricing engine's price
 * snapshots exist (P0.23) this amount is what policies are evaluated against.
 * @param holidayRule what to do with a recurring slot on a public holiday, or {@code null} for
 * the illustrative default ({@link HolidayRule})
 * @param serviceLocation where the service is, from the accepted offer's request: the agreement's
 * service-location snapshot, which never changes afterwards (Plan P1.SL). Booking always passes
 * one (P1.A1). {@code null} makes an agreement whose service location is unknown, like those made
 * before the snapshot existed: assignment can then neither search candidates for its occurrences
 * nor show job details.
 * @param jobDetails what the job is, from the accepted offer and its request: the service and
 * variant codes, the recipient's first name and the customer's notes, the agreement's job-details
 * snapshot, which never changes afterwards (Plan P1.SL2). Scheduling adds the service's risk tier
 * from the catalogue. Booking passes one (P1.A1, with {@link #withJobDetails}). {@code null} makes
 * an agreement whose job details are unknown, like those made before the snapshot existed:
 * assignment can then neither check eligibility for its occurrences nor show the job card.
 */
public record NewAgreement(UUID offerId, int offerVersion, AgreementKind kind, UUID payerCustomerId,
		UUID recipientCustomerId, @Nullable UUID businessAccountId, String policyKey, ZoneId serviceTimeZone,
		ScheduleRule schedule, Money agreedPrice, @Nullable HolidayRule holidayRule,
		@Nullable NewServiceLocation serviceLocation, @Nullable NewJobDetails jobDetails) {

	/**
	 * An agreement without a service-location snapshot. <b>Test-only</b>: it keeps the fixtures
	 * written before the snapshot existed (scheduling's, billing's and the Phase 0 exit-criteria
	 * tests) compiling until they move to a fake location, and production code must never call
	 * it ({@code NewAgreementConstructorTests} fails the build if it does). Booking passes a
	 * snapshot with the canonical constructor.
	 * @deprecated use the canonical constructor with a {@link NewServiceLocation}
	 */
	@Deprecated(forRemoval = true)
	public NewAgreement(UUID offerId, int offerVersion, AgreementKind kind, UUID payerCustomerId,
			UUID recipientCustomerId, @Nullable UUID businessAccountId, String policyKey, ZoneId serviceTimeZone,
			ScheduleRule schedule, Money agreedPrice, @Nullable HolidayRule holidayRule) {
		this(offerId, offerVersion, kind, payerCustomerId, recipientCustomerId, businessAccountId, policyKey,
				serviceTimeZone, schedule, agreedPrice, holidayRule, null, null);
	}

	/**
	 * An agreement with a service-location snapshot but no job details (Plan P1.SL's form, before
	 * P1.SL2). It keeps booking's call (P1.A1) compiling and working unchanged; booking moves to
	 * passing job details by adding {@code .withJobDetails(new NewJobDetails(...))} to it, or with
	 * the canonical constructor.
	 * @deprecated pass job details: {@link #withJobDetails} or the canonical constructor
	 */
	@Deprecated
	public NewAgreement(UUID offerId, int offerVersion, AgreementKind kind, UUID payerCustomerId,
			UUID recipientCustomerId, @Nullable UUID businessAccountId, String policyKey, ZoneId serviceTimeZone,
			ScheduleRule schedule, Money agreedPrice, @Nullable HolidayRule holidayRule,
			@Nullable NewServiceLocation serviceLocation) {
		this(offerId, offerVersion, kind, payerCustomerId, recipientCustomerId, businessAccountId, policyKey,
				serviceTimeZone, schedule, agreedPrice, holidayRule, serviceLocation, null);
	}

	public NewAgreement {
		Objects.requireNonNull(offerId, "offerId");
		if (offerVersion < 1) {
			throw new IllegalArgumentException("The offer version must be at least 1: " + offerVersion);
		}
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(payerCustomerId, "payerCustomerId");
		Objects.requireNonNull(recipientCustomerId, "recipientCustomerId");
		ConfigVersionRef.checkKey(policyKey);
		Objects.requireNonNull(serviceTimeZone, "serviceTimeZone");
		requireRuleFor(kind, schedule);
		Objects.requireNonNull(agreedPrice, "agreedPrice");
		if (agreedPrice.isNegative()) {
			throw new IllegalArgumentException("The agreed price must not be negative: " + agreedPrice);
		}
	}

	/** The same agreement with these job details (Plan P1.SL2), replacing any it had. */
	public NewAgreement withJobDetails(@Nullable NewJobDetails details) {
		return new NewAgreement(this.offerId, this.offerVersion, this.kind, this.payerCustomerId,
				this.recipientCustomerId, this.businessAccountId, this.policyKey, this.serviceTimeZone, this.schedule,
				this.agreedPrice, this.holidayRule, this.serviceLocation, details);
	}

	/**
	 * Checks that the rule's shape fits the agreement's kind: a one-time order has exactly one
	 * occurrence (Design §4.3), the others a weekly schedule.
	 */
	static void requireRuleFor(AgreementKind kind, ScheduleRule schedule) {
		Objects.requireNonNull(schedule, "schedule");
		boolean oneTime = schedule instanceof ScheduleRule.OneTime;
		if (oneTime != (kind == AgreementKind.ONE_TIME_ORDER)) {
			throw new IllegalArgumentException(
					"A one-time order has a one-time schedule, and other agreements a weekly one: " + kind);
		}
	}

}
