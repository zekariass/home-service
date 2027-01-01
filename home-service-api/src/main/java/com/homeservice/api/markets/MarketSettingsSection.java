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
 * <li>{@link #validated}: its content is validated, so drafts of it can be written. The others are
 * refused fail-closed (422 {@code not_supported}) until their validation is built (P1.Y1-2b).</li>
 * </ul>
 * Module sections (registered through an SPI) are a Follow-up: no module registers one yet.
 */
enum MarketSettingsSection {

	GENERAL("general", true, true, true),

	PHONE("phone", false, false, true),

	ADDRESS("address", false, true, true),

	ID_TYPES("id-types", false, true, true),

	CALENDAR("calendar", false, true, true),

	TAX("tax", true, true, false),

	INVOICE_NUMBERING("invoice-numbering", true, true, false),

	LEGAL_TERMS("legal-terms", false, true, true),

	LEGAL_PRIVACY_NOTICE("legal-privacy-notice", false, true, true),

	LEGAL_PROVIDER_AGREEMENT("legal-provider-agreement", false, true, true),

	PAYMENTS("payments", true, true, false),

	PAYOUTS("payouts", true, true, false),

	MESSAGING("messaging", false, true, false);

	/** The module that owns every section of this enum. */
	static final String OWNER_MODULE = "markets";

	private final String code;

	private final boolean approvalWhenLive;

	private final boolean requiredForGoLive;

	private final boolean validated;

	MarketSettingsSection(String code, boolean approvalWhenLive, boolean requiredForGoLive, boolean validated) {
		this.code = code;
		this.approvalWhenLive = approvalWhenLive;
		this.requiredForGoLive = requiredForGoLive;
		this.validated = validated;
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

	boolean validated() {
		return this.validated;
	}

	/** Whether publishing a version needs a checker's approval in a market of this status (Q4). */
	boolean approvalRequired(MarketStatus status) {
		return status == MarketStatus.LIVE && this.approvalWhenLive;
	}

	static Optional<MarketSettingsSection> of(String code) {
		return Arrays.stream(values()).filter(section -> section.code.equals(code)).findFirst();
	}

}
