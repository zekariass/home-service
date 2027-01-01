package com.homeservice.api.markets;

import org.jspecify.annotations.Nullable;

/**
 * The Market Pack items (markets.yaml, MARKET PACK; Design §13.4), in the order of §13.4, with the
 * §13.4 entry each belongs to. An AUTOMATIC item is a check the backend evaluates; an EVIDENCE item
 * is recorded by staff. Only LICENCES and DATA_PROTECTION_REGISTRATION may be NOT_APPLICABLE
 * (markets.yaml, Q10: a licence only with counsel's written note, which is the evidence's
 * reference).
 */
public enum MarketPackItem {

	LEGAL_ENTITY(Kind.EVIDENCE, 1, false),
	LICENCES(Kind.EVIDENCE, 1, true),
	BANKING(Kind.EVIDENCE, 1, false),
	CURRENCY_AND_ROUNDING(Kind.AUTOMATIC, 2, false),
	TRANSLATIONS_COMPLETE(Kind.AUTOMATIC, 3, false),
	ADDRESS_SCHEMA(Kind.AUTOMATIC, 4, false),
	GEOCODING_TESTED(Kind.EVIDENCE, 4, false),
	COVERAGE_ZONES(Kind.AUTOMATIC, 5, false),
	GATEWAYS_CONTRACTED(Kind.EVIDENCE, 6, false),
	PAYMENT_METHODS_ROUTED(Kind.AUTOMATIC, 6, false),
	TEST_PAYMENT_RECONCILED(Kind.AUTOMATIC, 6, false),
	PAYOUT_CHANNELS_ROUTED(Kind.AUTOMATIC, 7, false),
	PAYOUT_TESTED(Kind.EVIDENCE, 7, false),
	MESSAGING_SENDERS_CONFIGURED(Kind.AUTOMATIC, 8, false),
	SENDER_ID_APPROVED(Kind.EVIDENCE, 8, false),
	CRITICAL_TEMPLATES(Kind.AUTOMATIC, 8, false),
	PRICE_TEST_CASES_PASSING(Kind.AUTOMATIC, 9, false),
	CATALOGUE_REVIEWED(Kind.EVIDENCE, 9, false),
	ID_TYPES(Kind.AUTOMATIC, 10, false),
	PROVIDER_CHECKS_AND_TRAINING_REVIEWED(Kind.EVIDENCE, 10, false),
	TAXES_AND_NUMBERING_SET(Kind.AUTOMATIC, 11, false),
	TAX_ADVISOR_APPROVED(Kind.EVIDENCE, 11, false),
	LEGAL_DOCUMENTS_PUBLISHED(Kind.AUTOMATIC, 12, false),
	LEGAL_REVIEW(Kind.EVIDENCE, 12, false),
	DATA_PROTECTION_REGISTRATION(Kind.EVIDENCE, 12, true),
	HOLIDAYS_CURRENT_YEAR(Kind.AUTOMATIC, 13, false),
	BUSINESS_HOURS_SET(Kind.AUTOMATIC, 13, false),
	MODULE_SETTINGS_PUBLISHED(Kind.AUTOMATIC, 13, false),
	SUPPORT_READY(Kind.EVIDENCE, 14, false),
	/** Someone in the market may answer a provider's SOS; support's check (support.yaml, NOBODY TO ANSWER). */
	SOS_RESPONDERS_ASSIGNED(Kind.AUTOMATIC, 14, false),
	/** A guard of the contract (GO-LIVE), not a §13.4 entry. */
	NO_SCHEDULED_SETTINGS_VERSIONS(Kind.AUTOMATIC, null, false);

	public enum Kind {

		AUTOMATIC, EVIDENCE

	}

	private final Kind kind;

	private final @Nullable Integer packSection;

	private final boolean notApplicableAllowed;

	MarketPackItem(Kind kind, @Nullable Integer packSection, boolean notApplicableAllowed) {
		this.kind = kind;
		this.packSection = packSection;
		this.notApplicableAllowed = notApplicableAllowed;
	}

	public Kind kind() {
		return this.kind;
	}

	public @Nullable Integer packSection() {
		return this.packSection;
	}

	public boolean notApplicableAllowed() {
		return this.notApplicableAllowed;
	}

}
