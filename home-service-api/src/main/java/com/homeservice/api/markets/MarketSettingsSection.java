package com.homeservice.api.markets;

import java.util.Arrays;
import java.util.Optional;

/**
 * The markets module's own settings sections (markets.yaml, SETTINGS SECTIONS AND VERSIONS), in the
 * order Admin shows them: config type {@code markets.<code>}, key {@code default}.
 * <ul>
 * <li>{@link #approvalWhenLive}: Q4, decided (the owner accepted the recommended answer): on a LIVE
 * market, {@code general}, {@code tax}, {@code invoice-numbering}, {@code payments} and
 * {@code payouts} are published through maker-checker; in a DRAFT market no section is.</li>
 * <li>{@link #requiredForGoLive}: a Market Pack item needs a version of it in effect.</li>
 * </ul>
 * Module sections (registered through an SPI) are a Follow-up: no module registers one yet.
 */
enum MarketSettingsSection {

	GENERAL("general", true, true),

	PHONE("phone", false, false),

	ADDRESS("address", false, true),

	ID_TYPES("id-types", false, true),

	CALENDAR("calendar", false, true),

	TAX("tax", true, true),

	INVOICE_NUMBERING("invoice-numbering", true, true),

	LEGAL_TERMS("legal-terms", false, true),

	LEGAL_PRIVACY_NOTICE("legal-privacy-notice", false, true),

	LEGAL_PROVIDER_AGREEMENT("legal-provider-agreement", false, true),

	PAYMENTS("payments", true, true),

	PAYOUTS("payouts", true, true),

	MESSAGING("messaging", false, true);

	/** The module that owns every section of this enum. */
	static final String OWNER_MODULE = "markets";

	private final String code;

	private final boolean approvalWhenLive;

	private final boolean requiredForGoLive;

	MarketSettingsSection(String code, boolean approvalWhenLive, boolean requiredForGoLive) {
		this.code = code;
		this.approvalWhenLive = approvalWhenLive;
		this.requiredForGoLive = requiredForGoLive;
	}

	String code() {
		return this.code;
	}

	/** The config type's name, {@code markets.<code>}. */
	String typeName() {
		return OWNER_MODULE + "." + this.code;
	}

	boolean requiredForGoLive() {
		return this.requiredForGoLive;
	}

	/** Whether publishing a version needs a checker's approval in a market of this status (Q4). */
	boolean approvalRequired(MarketStatus status) {
		return status == MarketStatus.LIVE && this.approvalWhenLive;
	}

	static Optional<MarketSettingsSection> of(String code) {
		return Arrays.stream(values()).filter(section -> section.code.equals(code)).findFirst();
	}

}
