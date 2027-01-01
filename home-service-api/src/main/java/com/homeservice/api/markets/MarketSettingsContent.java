package com.homeservice.api.markets;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * The content of one settings section version (markets.yaml MarketSettingsContent): one JSON
 * document whose {@code section} says which section it is. The markets module's sections have
 * typed content; any other code is a module section ({@link ModuleSettings}), so the set stays open.
 * The members are listed in the contract's order.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "section",
		visible = true, defaultImpl = ModuleSettings.class)
@JsonSubTypes({ @JsonSubTypes.Type(value = GeneralSettings.class, name = "general"),
		@JsonSubTypes.Type(value = PhoneSettings.class, name = "phone"),
		@JsonSubTypes.Type(value = AddressSettings.class, name = "address"),
		@JsonSubTypes.Type(value = IdTypesSettings.class, name = "id-types"),
		@JsonSubTypes.Type(value = CalendarSettings.class, name = "calendar"),
		@JsonSubTypes.Type(value = TaxSettings.class, name = "tax"),
		@JsonSubTypes.Type(value = InvoiceNumberingSettings.class, name = "invoice-numbering"),
		@JsonSubTypes.Type(value = LegalDocumentSettings.class,
				names = { "legal-terms", "legal-privacy-notice", "legal-provider-agreement" }),
		@JsonSubTypes.Type(value = PaymentsSettings.class, name = "payments"),
		@JsonSubTypes.Type(value = PayoutsSettings.class, name = "payouts"),
		@JsonSubTypes.Type(value = MessagingSettings.class, name = "messaging") })
public sealed interface MarketSettingsContent permits GeneralSettings, PhoneSettings, AddressSettings, IdTypesSettings,
		CalendarSettings, TaxSettings, InvoiceNumberingSettings, LegalDocumentSettings, PaymentsSettings,
		PayoutsSettings, MessagingSettings, ModuleSettings {

	/** The section's code, the path's {@code {section}}. */
	String section();

}
