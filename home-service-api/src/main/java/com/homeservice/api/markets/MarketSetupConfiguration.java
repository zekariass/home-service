package com.homeservice.api.markets;

import java.util.List;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The markets module's settings sections as versioned configuration (markets.yaml, SETTINGS
 * SECTIONS AND VERSIONS): config type {@code markets.<section>}, key {@value #KEY}, one history per
 * market, one bean per {@link MarketSettingsSection}. Publication needs no approval from the
 * framework: whether a section needs maker-checker depends on the market's status (Q4), which the
 * markets module decides ({@link MarketSettingsService}).
 * <p>
 * Each type's validator checks what holds without the market: that the content is the section's
 * and, for {@code general}, {@link GeneralSettingsRules}. The rules that need the market (its
 * languages, its status) run in {@link MarketSettingsService} under the market row lock.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IntegrationAdapters.class)
class MarketSetupConfiguration {

	static final String GENERAL_TYPE = "markets." + GeneralSettings.SECTION;

	static final String GENERAL_TYPE_BEAN = "marketsGeneralConfigType";

	static final String KEY = "default";

	@Bean(GENERAL_TYPE_BEAN)
	ConfigType marketsGeneralConfigType(GeneralSettingsRules rules) {
		return ConfigType.builder(GENERAL_TYPE, 1).validator(content -> {
			GeneralSettings general;
			try {
				general = content.read(GeneralSettings.class);
			}
			catch (RuntimeException ex) {
				return List.of("the content is not a general section");
			}
			return rules.problems(general, "").stream().map(error -> error.pointer() + " " + error.code()).toList();
		}).build();
	}

	@Bean
	ConfigType marketsPhoneConfigType() {
		return section(MarketSettingsSection.PHONE, PhoneSettings.class);
	}

	@Bean
	ConfigType marketsAddressConfigType() {
		return section(MarketSettingsSection.ADDRESS, AddressSettings.class);
	}

	@Bean
	ConfigType marketsIdTypesConfigType() {
		return section(MarketSettingsSection.ID_TYPES, IdTypesSettings.class);
	}

	@Bean
	ConfigType marketsCalendarConfigType() {
		return section(MarketSettingsSection.CALENDAR, CalendarSettings.class);
	}

	@Bean
	ConfigType marketsTaxConfigType() {
		return section(MarketSettingsSection.TAX, TaxSettings.class);
	}

	@Bean
	ConfigType marketsInvoiceNumberingConfigType() {
		return section(MarketSettingsSection.INVOICE_NUMBERING, InvoiceNumberingSettings.class);
	}

	@Bean
	ConfigType marketsLegalTermsConfigType() {
		return section(MarketSettingsSection.LEGAL_TERMS, LegalDocumentSettings.class);
	}

	@Bean
	ConfigType marketsLegalPrivacyNoticeConfigType() {
		return section(MarketSettingsSection.LEGAL_PRIVACY_NOTICE, LegalDocumentSettings.class);
	}

	@Bean
	ConfigType marketsLegalProviderAgreementConfigType() {
		return section(MarketSettingsSection.LEGAL_PROVIDER_AGREEMENT, LegalDocumentSettings.class);
	}

	@Bean
	ConfigType marketsPaymentsConfigType() {
		return section(MarketSettingsSection.PAYMENTS, PaymentsSettings.class);
	}

	@Bean
	ConfigType marketsPayoutsConfigType() {
		return section(MarketSettingsSection.PAYOUTS, PayoutsSettings.class);
	}

	@Bean
	ConfigType marketsMessagingConfigType() {
		return section(MarketSettingsSection.MESSAGING, MessagingSettings.class);
	}

	/** A section's type, whose validator accepts only that section's content. */
	private static ConfigType section(MarketSettingsSection section, Class<? extends MarketSettingsContent> type) {
		return ConfigType.builder(section.typeName(), 1)
			.validator(content -> isSection(content, section, type) ? List.of()
					: List.of("the content is not a " + section.code() + " section"))
			.build();
	}

	private static boolean isSection(ConfigContent content, MarketSettingsSection section,
			Class<? extends MarketSettingsContent> type) {
		try {
			MarketSettingsContent read = content.read(MarketSettingsContent.class);
			return type.isInstance(read) && section.code().equals(read.section());
		}
		catch (RuntimeException ex) {
			return false;
		}
	}

}
