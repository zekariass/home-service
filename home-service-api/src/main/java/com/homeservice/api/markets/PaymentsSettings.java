package com.homeservice.api.markets;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The {@code payments} section (markets.yaml PaymentsSettingsContent): gateways with REFERENCES to
 * their credentials, payment methods and their routes. Modelled so versions read back as the
 * contract says; writes are refused until its validation is built (P1.Y1-2b).
 */
public record PaymentsSettings(String section, FeeTreatment feeTreatment, List<PaymentGateway> gateways,
		List<PaymentMethodSetting> methods) implements MarketSettingsContent {

	public enum FeeTreatment {

		ABSORBED, PASSED_ON

	}

	/** AdminPaymentGateway. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PaymentGateway(String code, String adapter, Boolean enabled, SecretReference credentials,
			@Nullable SecretReference webhookSigningSecret) {

	}

	/** AdminPaymentRoute. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PaymentRoute(String gateway, @Nullable String gatewayMethod) {

	}

	/** An amount in the market's currency, as MoneyAmount: a decimal string and the currency. */
	public record PaymentAmount(String amount, String currency) {

	}

	/** billing.yaml PaymentMethodGroup. */
	public enum Group {

		MOBILE_MONEY, BANK_WALLET, CARD, BANK_TRANSFER

	}

	/** billing.yaml PaymentCustomerAction. */
	public enum CustomerAction {

		REDIRECT, APPROVE_ON_PHONE

	}

	/** AdminPaymentMethodSetting. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PaymentMethodSetting(String code, Boolean enabled, Group group, List<SettingsText> names, @Nullable String iconUrl,
			CustomerAction customerAction, Boolean requiresPhoneNumber, @Nullable Integer customerActionTimeoutSeconds,
			@Nullable PaymentAmount minimumAmount, @Nullable PaymentAmount maximumAmount, List<PaymentRoute> routes) {

	}

}
