package com.homeservice.api.markets;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.homeservice.api.markets.MarketSetupException.InputError;
import com.homeservice.api.markets.PaymentsSettings.CustomerAction;
import com.homeservice.api.markets.PaymentsSettings.PaymentAmount;
import com.homeservice.api.markets.PaymentsSettings.PaymentGateway;
import com.homeservice.api.markets.PaymentsSettings.PaymentMethodSetting;
import com.homeservice.api.markets.PaymentsSettings.PaymentRoute;
import com.homeservice.api.shared.money.CurrencyDefinition;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The checks of the tax, invoice-numbering, payments, payouts and messaging sections
 * ({@link MoneySettingsRules}), without Spring. Market XA in the test currency XTS (two decimals),
 * with English and Amharic; every value is ILLUSTRATIVE and every secret name made up.
 */
class MoneySettingsRulesTests {

	static final MarketSettingsRules.Market MARKET = new MarketSettingsRules.Market("XA", MarketStatus.DRAFT,
			"Example market", "XTS", List.of("en", "am"), "en", "Etc/GMT-3");

	static final Map<String, CurrencyDefinition> CURRENCIES = Map.of("XTS", new CurrencyDefinition("XTS", 2), "UGX",
			new CurrencyDefinition("UGX", 0));

	static final IntegrationAdapters ADAPTERS = new IntegrationAdapters(List.of(
			new IntegrationAdapters.Adapter("fake", IntegrationAdapters.Kind.PAYMENT_GATEWAY, List.of()),
			new IntegrationAdapters.Adapter("fake-payout", IntegrationAdapters.Kind.PAYOUT_CHANNEL, List.of()),
			new IntegrationAdapters.Adapter("fake-sms", IntegrationAdapters.Kind.MESSAGING,
					List.of(MessagingSettings.Channel.SMS)),
			new IntegrationAdapters.Adapter("fake-push", IntegrationAdapters.Kind.MESSAGING,
					List.of(MessagingSettings.Channel.PUSH))));

	/** Built at run time, so no scanner takes the test sources for real keys. */
	static final String UUID_PROBE = String.join("-", "3f2a1b4c", "5d6e", "4f80", "9a1b", "2c3d4e5f6a7b");

	static final String AWS_STYLE_PROBE = String.join("/", "wJalrXUtnFEMI", "K7MDENG", "bPxRfiCY" + "EXAMPLEKEY");

	static final String GOOGLE_STYLE_PROBE = "AIza" + "SyD-9tSrke72PouQMnMX-a7eZSW0jkFMBWY";

	final MoneySettingsRules rules = new MoneySettingsRules(ADAPTERS,
			code -> Optional.ofNullable(CURRENCIES.get(code)));

	// --- tax ---

	@Test
	void aValidTaxSectionHasNoProblems() {
		assertThat(problems(tax(vat("VAT", "15"), withholding("WHT", "2.5", SettingsRoundingMode.HALF_UP)))).isEmpty();
		assertThat(problems(tax())).as("a market may charge no tax").isEmpty();
		assertThat(problems(tax(vat("VAT", "100")))).isEmpty();
	}

	@Test
	void aRateIsADecimalAboveZeroAndAtMostAHundred() {
		assertThat(problems(tax(vat("VAT", "0")))).containsExactly(error("/content/taxes/0/ratePercent", "rate_out_of_range"));
		assertThat(problems(tax(vat("VAT", "100.0001"))))
			.containsExactly(error("/content/taxes/0/ratePercent", "rate_out_of_range"));
		assertThat(problems(tax(vat("VAT", "12.34567")))).containsExactly(error("/content/taxes/0/ratePercent", "invalid"));
		assertThat(problems(tax(vat("VAT", "-1")))).containsExactly(error("/content/taxes/0/ratePercent", "invalid"));
	}

	@Test
	void aPayoutTaxNamesItsRoundingAndIsNeverIncludedInAPrice() {
		assertThat(problems(tax(withholding("WHT", "2", null))))
			.containsExactly(error("/content/taxes/0/roundingMode", "rounding_required"));
		TaxSettings.MarketTax included = new TaxSettings.MarketTax("WHT", TaxSettings.Kind.WITHHOLDING, texts(), "2",
				TaxSettings.AppliesTo.PROVIDER_PAYOUTS, true, SettingsRoundingMode.DOWN, true);
		assertThat(problems(tax(included))).containsExactly(error("/content/taxes/0/includedInPrice", "invalid"));
	}

	@Test
	void taxCodesSellerAndListSizeAreChecked() {
		assertThat(problems(tax(vat("VAT", "15"), vat("VAT", "5"))))
			.containsExactly(error("/content/taxes/1/code", "duplicate_code"));
		assertThat(problems(tax(vat("vat", "15")))).containsExactly(error("/content/taxes/0/code", "invalid"));
		TaxSettings.MarketTax[] many = new TaxSettings.MarketTax[MoneySettingsRules.MAX_TAXES + 1];
		for (int i = 0; i < many.length; i++) {
			many[i] = vat("VAT_" + i, "1");
		}
		assertThat(problems(tax(many))).containsExactly(error("/content/taxes", "invalid"));
		assertThat(problems(new TaxSettings("tax", true, new TaxSettings.TaxSeller(" ", "TIN 0001/2"), List.of())))
			.containsExactly(error("/content/seller/legalName", "invalid"));
		assertThat(problems(new TaxSettings("tax", true, new TaxSettings.TaxSeller("Example Ltd", "#1"), List.of())))
			.containsExactly(error("/content/seller/taxRegistrationNumber", "invalid"));
	}

	// --- invoice-numbering ---

	@Test
	void aValidNumberingHasOneInvoiceAndOneCreditNoteSeries() {
		assertThat(problems(numbering(series("INVOICE", "INV-"), series("CREDIT_NOTE", "CN-")))).isEmpty();
		assertThat(problems(numbering(series("INVOICE", "INV"), series("CREDIT_NOTE", "INV-C")))).isEmpty();
		assertThat(problems(numbering(series("INVOICE", "INV-")))).containsExactly(error("/content/series", "invalid"));
		assertThat(problems(numbering(series("INVOICE", "INV-"), series("INVOICE", "CN-"))))
			.containsExactly(error("/content/series/1/series", "duplicate_code"));
	}

	@Test
	void theTwoPrefixesNeverGiveTheSameNumber() {
		assertThat(problems(numbering(series("INVOICE", "INV"), series("CREDIT_NOTE", "INV"))))
			.containsExactly(error("/content/series/1/prefix", "duplicate_code"));
		assertThat(problems(numbering(series("INVOICE", "A1"), series("CREDIT_NOTE", "A"))))
			.containsExactly(error("/content/series/1/prefix", "duplicate_code"));
		assertThat(MoneySettingsRules.overlapping("INV", "INV12")).isTrue();
		assertThat(MoneySettingsRules.overlapping("INV", "INV-1")).isFalse();
	}

	@Test
	void aSeriesIsAPrefixDigitsAndAFirstNumberBillingCanRender() {
		InvoiceNumberingSettings.NumberSeries lower = new InvoiceNumberingSettings.NumberSeries(
				InvoiceNumberingSettings.Kind.INVOICE, "inv-", 6, 1L);
		InvoiceNumberingSettings.NumberSeries wide = new InvoiceNumberingSettings.NumberSeries(
				InvoiceNumberingSettings.Kind.CREDIT_NOTE, "CN-", 13, MoneySettingsRules.MAX_FIRST_NUMBER + 1);
		assertThat(problems(numbering(lower, wide))).containsExactly(error("/content/series/0/prefix", "invalid"),
				error("/content/series/1/minimumDigits", "invalid"), error("/content/series/1/firstNumber", "invalid"));
		InvoiceNumberingSettings.NumberSeries largest = new InvoiceNumberingSettings.NumberSeries(
				InvoiceNumberingSettings.Kind.INVOICE, "ABCDEFGHIJKLMNOP", 12, MoneySettingsRules.MAX_FIRST_NUMBER);
		assertThat(problems(numbering(largest, series("CREDIT_NOTE", "CN-")))).isEmpty();
	}

	// --- payments ---

	@Test
	void aValidPaymentsSectionHasNoProblems() {
		assertThat(problems(payments(List.of(gateway("main", "fake")), List.of(wallet(), card())))).isEmpty();
		assertThat(problems(payments(List.of(), List.of()))).isEmpty();
	}

	@Test
	void passedOnFeesAreNotSupported() {
		PaymentsSettings passedOn = new PaymentsSettings("payments", PaymentsSettings.FeeTreatment.PASSED_ON, List.of(),
				List.of());
		assertThat(problems(passedOn)).containsExactly(error("/content/feeTreatment", "not_supported"));
	}

	@Test
	void aGatewayIsOneOfTheCellsPaymentGatewaysWithSecretsInTheMarketsNamespace() {
		assertThat(problems(payments(List.of(gateway("main", "chapa")), List.of())))
			.containsExactly(error("/content/gateways/0/adapter", "unknown_adapter"));
		assertThat(problems(payments(List.of(gateway("main", "fake-sms")), List.of())))
			.containsExactly(error("/content/gateways/0/adapter", "adapter_kind_mismatch"));
		assertThat(problems(payments(List.of(gateway("main", "fake"), gateway("main", "fake")), List.of())))
			.containsExactly(error("/content/gateways/1/code", "duplicate_code"));
		PaymentGateway otherMarket = new PaymentGateway("main", "fake", true,
				new SecretReference("markets/xb/payments/fake/api-key", null), null);
		assertThat(problems(payments(List.of(otherMarket), List.of())))
			.containsExactly(error("/content/gateways/0/credentials/secretName", "secret_outside_market"));
		PaymentGateway climbing = new PaymentGateway("main", "fake", true,
				new SecretReference("markets/xa/../cell/database", "key 1"),
				new SecretReference("markets/xa/payments//webhook", null));
		assertThat(problems(payments(List.of(climbing), List.of())))
			.containsExactly(error("/content/gateways/0/credentials/secretName", "secret_outside_market"),
					error("/content/gateways/0/credentials/keyId", "invalid"),
					error("/content/gateways/0/webhookSigningSecret/secretName", "secret_outside_market"));
		PaymentGateway upperCase = new PaymentGateway("main", "fake", true,
				new SecretReference("markets/xa/Payments/key", null), null);
		assertThat(problems(payments(List.of(upperCase), List.of())))
			.containsExactly(error("/content/gateways/0/credentials/secretName", "invalid"));
	}

	@Test
	void aMethodRoutesToTheSectionsGatewaysOnce() {
		PaymentMethodSetting unrouted = method("wallet", CustomerAction.REDIRECT, null, null, null,
				List.of(new PaymentRoute("other", null), new PaymentRoute("main", "bad method!"),
						new PaymentRoute("main", null)));
		assertThat(problems(payments(List.of(gateway("main", "fake")), List.of(unrouted)))).containsExactly(
				error("/content/methods/0/routes/0/gateway", "unknown_gateway"),
				error("/content/methods/0/routes/1/gatewayMethod", "invalid"),
				error("/content/methods/0/routes/2/gateway", "duplicate_code"));
		PaymentMethodSetting noRoute = method("wallet", CustomerAction.REDIRECT, null, null, null, List.of());
		assertThat(problems(payments(List.of(gateway("main", "fake")), List.of(noRoute))))
			.containsExactly(error("/content/methods/0/routes", "invalid"));
		assertThat(problems(payments(List.of(gateway("main", "fake")), List.of(card(), card()))))
			.containsExactly(error("/content/methods/1/code", "duplicate_code"));
	}

	@Test
	void aMethodsAmountsAreInTheMarketsCurrencyWithItsDecimals() {
		assertThat(problems(withAmounts(amount("10.00", "UGX"), null)))
			.containsExactly(error("/content/methods/0/minimumAmount/currency", "currency_mismatch"));
		assertThat(problems(withAmounts(amount("10.00", "ZZZ"), null)))
			.containsExactly(error("/content/methods/0/minimumAmount/currency", "unknown_currency"));
		assertThat(problems(withAmounts(amount("10.5", "XTS"), null)))
			.containsExactly(error("/content/methods/0/minimumAmount/amount", "invalid"));
		assertThat(problems(withAmounts(amount("0.00", "XTS"), null)))
			.containsExactly(error("/content/methods/0/minimumAmount/amount", "invalid"));
		assertThat(problems(withAmounts(amount("20.00", "XTS"), amount("10.00", "XTS"))))
			.containsExactly(error("/content/methods/0/maximumAmount", "invalid"));
		assertThat(problems(withAmounts(amount("10.00", "XTS"), amount("10.00", "XTS")))).isEmpty();
	}

	@Test
	void aMethodHasANameAnHttpsIconAndACountdownOnlyWhenApprovedOnThePhone() {
		PaymentMethodSetting redirectWithCountdown = method("card", CustomerAction.REDIRECT, 60, null, null, routes());
		PaymentMethodSetting phoneWithout = method("wallet", CustomerAction.APPROVE_ON_PHONE, null, null, null, routes());
		PaymentMethodSetting zero = method("wallet-2", CustomerAction.APPROVE_ON_PHONE, 0, null, null, routes());
		assertThat(problems(payments(List.of(gateway("main", "fake")), List.of(redirectWithCountdown, phoneWithout, zero))))
			.containsExactly(error("/content/methods/0/customerActionTimeoutSeconds", "invalid"),
					error("/content/methods/1/customerActionTimeoutSeconds", "invalid"),
					error("/content/methods/2/customerActionTimeoutSeconds", "invalid"));
		PaymentMethodSetting unnamed = new PaymentMethodSetting("card", true, PaymentsSettings.Group.CARD, List.of(),
				"http://static.example.test/card.svg", CustomerAction.REDIRECT, false, null, null, null, routes());
		assertThat(problems(payments(List.of(gateway("main", "fake")), List.of(unnamed))))
			.containsExactly(error("/content/methods/0/names", "invalid"), error("/content/methods/0/iconUrl", "invalid"));
	}

	// --- payouts ---

	@Test
	void aPayoutChannelIsOneOfTheCellsPayoutAdaptersWithCredentialsUnlessABankFile() {
		assertThat(problems(payouts(channel("bank-file", PayoutsSettings.Kind.BANK_FILE, "fake-payout", null),
				channel("mobile", PayoutsSettings.Kind.MOBILE_MONEY, "fake-payout", credentials("payouts/mobile")))))
			.isEmpty();
		assertThat(problems(payouts(channel("mobile", PayoutsSettings.Kind.MOBILE_MONEY, "fake-payout", null))))
			.containsExactly(error("/content/channels/0/credentials", "invalid"));
		assertThat(problems(payouts(channel("mobile", PayoutsSettings.Kind.GATEWAY_TRANSFER, "fake", null))))
			.containsExactly(error("/content/channels/0/adapter", "adapter_kind_mismatch"),
					error("/content/channels/0/credentials", "invalid"));
		assertThat(problems(payouts(channel("a", PayoutsSettings.Kind.BANK_FILE, "fake-payout", null),
				channel("a", PayoutsSettings.Kind.BANK_FILE, "fake-payout", null))))
			.containsExactly(error("/content/channels/1/code", "duplicate_code"));
	}

	// --- messaging ---

	@Test
	void oneEnabledSenderPerChannelOfAnAdapterThatSendsOnIt() {
		assertThat(problems(messaging(sender("fake-sms", "EXAMPLE", true), sender("fake-sms", "+15550100", false))))
			.isEmpty();
		assertThat(problems(messaging(sender("fake-sms", "EXAMPLE", true), sender("fake-sms", "12345", true))))
			.containsExactly(error("/content/senders/1/channel", "duplicate_code"));
		MessagingSettings.MessagingSender email = new MessagingSettings.MessagingSender(MessagingSettings.Channel.EMAIL,
				"fake-sms", "no-reply@example.test", true, credentials("messaging/email"));
		assertThat(problems(messaging(email))).containsExactly(error("/content/senders/0/adapter", "adapter_kind_mismatch"));
		assertThat(problems(messaging(sender("fake", "EXAMPLE", true))))
			.containsExactly(error("/content/senders/0/adapter", "adapter_kind_mismatch"));
	}

	@Test
	void aSenderIdHasItsChannelsForm() {
		assertThat(problems(messaging(sender("fake-sms", "EXAMPLE SENDER", true))))
			.containsExactly(error("/content/senders/0/senderId", "invalid"));
		assertThat(problems(messaging(sender("fake-sms", "+0123", true))))
			.containsExactly(error("/content/senders/0/senderId", "invalid"));
		assertThat(problems(messaging(sender("fake-sms", "Example 1", true)))).isEmpty();
	}

	// --- secrets ---

	@Test
	void aSecretLookingValueIsRefusedWhereverItIs() {
		TaxSettings tax = new TaxSettings("tax", true,
				new TaxSettings.TaxSeller("Example " + "AbC1".repeat(6), null), List.of());
		assertThat(problems(tax)).containsExactly(error("/content/seller/legalName", "looks_like_secret"));
		PaymentGateway hashed = new PaymentGateway("main", "fake", true,
				new SecretReference("markets/xa/9f86d081884c7d659a2feaa0c55ad015", null), null);
		assertThat(problems(payments(List.of(hashed), List.of())))
			.containsExactly(error("/content/gateways/0/credentials/secretName", "looks_like_secret"));
		assertThat(problems(messaging(sender("fake-sms", "EXAMPLE", true)))).isEmpty();
	}

	@Test
	void onlyLongRunsMixingLettersAndDigitsLookLikeSecrets() {
		assertThat(MoneySettingsRules.looksLikeSecret("xY9".repeat(12) + ".e30", true)).isTrue();
		assertThat(MoneySettingsRules.looksLikeSecret("EXAMPLE_TEST-" + "Ab12".repeat(6), true)).isTrue();
		assertThat(MoneySettingsRules.looksLikeSecret("markets/xa/payments/fake/api-key-2027-01", true)).isFalse();
		assertThat(MoneySettingsRules.looksLikeSecret("Example Services Private Limited Company", true)).isFalse();
		assertThat(MoneySettingsRules.looksLikeSecret("https://static.example.test/v2/payment-methods/fake-wallet.svg", true))
			.isFalse();
		assertThat(MoneySettingsRules.looksLikeSecret("ABCDEFGHIJKLMNOPQRSTUVWXYZ", true)).isFalse();
		assertThat(MoneySettingsRules.looksLikeSecret("123456789012345678901234567890", true)).isFalse();
	}

	@Test
	void uuidsAndLongMixedCaseKeysAreRefusedButAKeyIdMayBeAUuid() {
		PaymentGateway uuidName = new PaymentGateway("main", "fake", true,
				new SecretReference("markets/xa/" + UUID_PROBE, UUID_PROBE), null);
		assertThat(problems(payments(List.of(uuidName), List.of())))
			.containsExactly(error("/content/gateways/0/credentials/secretName", "looks_like_secret"));
		TaxSettings.MarketTax labelled = new TaxSettings.MarketTax("VAT", TaxSettings.Kind.VAT,
				List.of(new SettingsText("en", "VAT " + UUID_PROBE, false)), "15", TaxSettings.AppliesTo.CUSTOMER_CHARGES,
				true, null, true);
		assertThat(problems(tax(labelled))).containsExactly(error("/content/taxes/0/names/0/text", "looks_like_secret"));
		MessagingSettings.MessagingSender push = new MessagingSettings.MessagingSender(MessagingSettings.Channel.PUSH,
				"fake-push", UUID_PROBE, true, credentials("messaging/push"));
		assertThat(problems(messaging(push))).containsExactly(error("/content/senders/0/senderId", "looks_like_secret"));
		for (String probe : List.of(AWS_STYLE_PROBE, GOOGLE_STYLE_PROBE)) {
			assertThat(MoneySettingsRules.looksLikeSecret(probe, false)).as(probe).isTrue();
			assertThat(problems(new TaxSettings("tax", true, new TaxSettings.TaxSeller("Example " + probe, null),
					List.of()))).as(probe).containsExactly(error("/content/seller/legalName", "looks_like_secret"));
		}
		assertThat(MoneySettingsRules.looksLikeSecret(UUID_PROBE, false)).isFalse();
	}

	@Test
	void anIconUrlHasNoUserInfoQueryOrFragment() {
		for (String url : List.of("https://user:pass@static.example.test/card.svg",
				"https://static.example.test/card.svg?key=example", "https://static.example.test/card.svg#example")) {
			PaymentMethodSetting card = new PaymentMethodSetting("card", true, PaymentsSettings.Group.CARD, texts(), url,
					CustomerAction.REDIRECT, false, null, null, null, routes());
			assertThat(problems(payments(List.of(gateway("main", "fake")), List.of(card)))).as(url)
				.containsExactly(error("/content/methods/0/iconUrl", "invalid"));
		}
	}

	@Test
	void aSecretNameCannotClimbOutOfTheNamespaceFromTheMiddle() {
		PaymentGateway climbing = new PaymentGateway("main", "fake", true,
				new SecretReference("markets/xa/a/../../xb/key", null), null);
		assertThat(problems(payments(List.of(climbing), List.of())))
			.containsExactly(error("/content/gateways/0/credentials/secretName", "secret_outside_market"));
	}

	@Test
	void ratesAndAmountsHaveNoLeadingZeros() {
		assertThat(problems(tax(vat("VAT", "000.5")))).containsExactly(error("/content/taxes/0/ratePercent", "invalid"));
		assertThat(problems(tax(vat("VAT", "0.5")))).isEmpty();
		assertThat(problems(withAmounts(amount("0001.00", "XTS"), null)))
			.containsExactly(error("/content/methods/0/minimumAmount/amount", "invalid"));
	}

	@Test
	void anAlphanumericSmsSenderHasNoLeadingOrTrailingSpace() {
		assertThat(problems(messaging(sender("fake-sms", " EXAMPLE", true))))
			.containsExactly(error("/content/senders/0/senderId", "invalid"));
		assertThat(problems(messaging(sender("fake-sms", "EXAMPLE ", true))))
			.containsExactly(error("/content/senders/0/senderId", "invalid"));
	}

	@Test
	void routesAreNotCheckedAgainstARefusedGatewayList() {
		List<PaymentGateway> many = new ArrayList<>();
		for (int i = 0; i <= MoneySettingsRules.MAX_GATEWAYS; i++) {
			many.add(gateway("gateway-" + i, "fake"));
		}
		assertThat(problems(payments(many, List.of(card())))).containsExactly(error("/content/gateways", "invalid"));
	}

	// --- helpers ---

	private List<InputError> problems(MarketSettingsContent content) {
		List<InputError> errors = new ArrayList<>();
		this.rules.check(content, MARKET, errors);
		return errors;
	}

	static InputError error(String pointer, String code) {
		return new InputError(pointer, code);
	}

	static List<SettingsText> texts() {
		return List.of(new SettingsText("en", "Example", false), new SettingsText("am", "Example", true));
	}

	static TaxSettings tax(TaxSettings.MarketTax... taxes) {
		return new TaxSettings("tax", true, new TaxSettings.TaxSeller("Example Services Ltd (example)", "TIN 0001/2"),
				List.of(taxes));
	}

	static TaxSettings.MarketTax vat(String code, String rate) {
		return new TaxSettings.MarketTax(code, TaxSettings.Kind.VAT, texts(), rate, TaxSettings.AppliesTo.CUSTOMER_CHARGES,
				true, null, true);
	}

	static TaxSettings.MarketTax withholding(String code, String rate, SettingsRoundingMode rounding) {
		return new TaxSettings.MarketTax(code, TaxSettings.Kind.WITHHOLDING, texts(), rate,
				TaxSettings.AppliesTo.PROVIDER_PAYOUTS, false, rounding, true);
	}

	static InvoiceNumberingSettings numbering(InvoiceNumberingSettings.NumberSeries... series) {
		return new InvoiceNumberingSettings("invoice-numbering", true, List.of(series));
	}

	static InvoiceNumberingSettings.NumberSeries series(String kind, String prefix) {
		return new InvoiceNumberingSettings.NumberSeries(InvoiceNumberingSettings.Kind.valueOf(kind), prefix, 6, 1L);
	}

	static SecretReference credentials(String name) {
		return new SecretReference("markets/xa/" + name, null);
	}

	static PaymentGateway gateway(String code, String adapter) {
		return new PaymentGateway(code, adapter, true, credentials("payments/" + adapter + "/api-key"),
				credentials("payments/" + adapter + "/webhook"));
	}

	static List<PaymentRoute> routes() {
		return List.of(new PaymentRoute("main", null));
	}

	static PaymentMethodSetting method(String code, CustomerAction action, Integer timeout, PaymentAmount minimum,
			PaymentAmount maximum, List<PaymentRoute> routes) {
		return new PaymentMethodSetting(code, true, PaymentsSettings.Group.MOBILE_MONEY, texts(), null, action,
				action == CustomerAction.APPROVE_ON_PHONE, timeout, minimum, maximum, routes);
	}

	static PaymentMethodSetting wallet() {
		return new PaymentMethodSetting("fake-wallet", true, PaymentsSettings.Group.MOBILE_MONEY, texts(),
				"https://static.example.test/payment-methods/fake-wallet.svg", CustomerAction.APPROVE_ON_PHONE, true, 180,
				amount("1.00", "XTS"), amount("100000.00", "XTS"), List.of(new PaymentRoute("main", "wallet")));
	}

	static PaymentMethodSetting card() {
		return method("fake-card", CustomerAction.REDIRECT, null, null, null, routes());
	}

	static PaymentAmount amount(String amount, String currency) {
		return new PaymentAmount(amount, currency);
	}

	private static PaymentsSettings withAmounts(PaymentAmount minimum, PaymentAmount maximum) {
		return payments(List.of(gateway("main", "fake")),
				List.of(method("card", CustomerAction.REDIRECT, null, minimum, maximum, routes())));
	}

	static PaymentsSettings payments(List<PaymentGateway> gateways, List<PaymentMethodSetting> methods) {
		return new PaymentsSettings("payments", PaymentsSettings.FeeTreatment.ABSORBED, gateways, methods);
	}

	static PayoutsSettings.PayoutChannel channel(String code, PayoutsSettings.Kind kind, String adapter,
			SecretReference credentials) {
		return new PayoutsSettings.PayoutChannel(code, kind, texts(), adapter, true, credentials);
	}

	static PayoutsSettings payouts(PayoutsSettings.PayoutChannel... channels) {
		return new PayoutsSettings("payouts", List.of(channels));
	}

	static MessagingSettings.MessagingSender sender(String adapter, String senderId, boolean enabled) {
		return new MessagingSettings.MessagingSender(MessagingSettings.Channel.SMS, adapter, senderId, enabled,
				credentials("messaging/sms"));
	}

	static MessagingSettings messaging(MessagingSettings.MessagingSender... senders) {
		return new MessagingSettings("messaging", List.of(senders));
	}

}
