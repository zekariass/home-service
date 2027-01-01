package com.homeservice.api.markets;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.homeservice.api.markets.MarketSetupException.InputError;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The checks of the {@code tax}, {@code invoice-numbering}, {@code payments}, {@code payouts} and
 * {@code messaging} sections (markets.yaml, their content schemas), each problem with its JSON
 * pointer under {@code /content}. They check the FORM of the values; every rate, limit and method
 * is the market's configuration, not a rule of this class.
 * <ul>
 * <li>Every string of these sections is refused as {@code looks_like_secret} when it holds a run of
 * 24 or more letters, digits, {@code +} or {@code =} with both a letter and a digit (a token, a
 * hash); a run of 32 or more of those and {@code /}, {@code _} or {@code -} with an upper-case
 * letter, a lower-case letter and a digit (AWS- and Google-style keys, base64url); or a UUID (except
 * a secret reference's {@code keyId}). A credential is only ever NAMED, by a secret reference
 * (SECRETS). A short password cannot be told from a word, so it is not detected.</li>
 * <li>A secret reference names an entry under the market's namespace {@code markets/<code>/}, with
 * no empty, {@code .} or {@code ..} segment ({@code secret_outside_market}).</li>
 * <li>An adapter is one of this cell's ({@link IntegrationAdapters}; {@code unknown_adapter}) of the
 * right kind, and a messaging adapter sends on the sender's channel ({@code adapter_kind_mismatch}).</li>
 * <li>Lists have at most the {@code MAX_*} items below: API limits, ILLUSTRATIVE, not business
 * rules. A longer list is refused at the list, and its items are not checked.</li>
 * </ul>
 */
@Component
class MoneySettingsRules {

	/** ILLUSTRATIVE API limits: the most items of each list. */
	static final int MAX_TAXES = 20;

	static final int MAX_GATEWAYS = 20;

	static final int MAX_METHODS = 50;

	static final int MAX_ROUTES = 10;

	static final int MAX_CHANNELS = 20;

	static final int MAX_SENDERS = 20;

	static final int MAX_URL_LENGTH = 2000;

	/** The largest first number: with a prefix of 16, a number then has at most 28 of billing's 32 characters. */
	static final long MAX_FIRST_NUMBER = 999_999_999_999L;

	private static final String AT = MarketSettingsRules.AT;

	private static final String INVALID = "invalid";

	private static final String DUPLICATE = "duplicate_code";

	private static final Pattern TAX_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,39}");

	/** SettingCode, AdapterCode and billing's PaymentMethodCode. */
	private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");

	/** No leading zero: {@code 0.5} and {@code 15}, never {@code 000.5}. */
	private static final Pattern RATE = Pattern.compile("(0|[1-9][0-9]{0,2})(\\.[0-9]{1,4})?");

	private static final Pattern REGISTRATION_NUMBER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}");

	private static final Pattern PREFIX = Pattern.compile("[A-Z0-9][A-Z0-9-]{0,15}");

	private static final Pattern GATEWAY_METHOD = Pattern.compile("[A-Za-z0-9._-]{1,64}");

	/** At most numeric(19,4): 15 digits before the point and 4 after. */
	private static final Pattern AMOUNT = Pattern.compile("(0|[1-9][0-9]{0,14})(\\.[0-9]{1,4})?");

	private static final Pattern SECRET_NAME = Pattern.compile("markets/[a-z]{2}/[a-z0-9][a-z0-9/_.-]{0,114}[a-z0-9]");

	private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

	private static final Pattern SECRET_LIKE = Pattern.compile("[A-Za-z0-9+=]{24,}");

	private static final Pattern LONG_KEY_LIKE = Pattern.compile("[A-Za-z0-9+/=_-]{32,}");

	private static final Pattern UUID_LIKE = Pattern
		.compile("[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}");

	private static final Pattern E164 = Pattern.compile("\\+[1-9][0-9]{6,14}");

	/** An SMS sender: an international number, a short code, or an alphanumeric ID of at most 11 characters. */
	private static final Pattern SMS_SENDER = Pattern
		.compile("\\+[1-9][0-9]{6,14}|[0-9]{3,8}|(?=.*[A-Za-z])[A-Za-z0-9](?:[A-Za-z0-9 ]{0,9}[A-Za-z0-9])?");

	private static final Pattern EMAIL_SENDER = Pattern
		.compile("[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,62}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,62}[A-Za-z0-9])?)+");

	private static final Pattern TELEGRAM_SENDER = Pattern.compile("@?[A-Za-z][A-Za-z0-9_]{4,31}");

	private static final Pattern PUSH_SENDER = Pattern.compile("[A-Za-z0-9._:-]{1,100}");

	private final IntegrationAdapters adapters;

	private final CurrencyDefinitions currencies;

	MoneySettingsRules(IntegrationAdapters adapters, CurrencyDefinitions currencies) {
		this.adapters = adapters;
		this.currencies = currencies;
	}

	/** The section's problems for the market, added to {@code errors}. */
	void check(MarketSettingsContent content, MarketSettingsRules.Market market, List<InputError> errors) {
		secretLike(content, AT, errors);
		switch (content) {
			case TaxSettings tax -> tax(tax, market, errors);
			case InvoiceNumberingSettings numbering -> numbering(numbering, errors);
			case PaymentsSettings payments -> payments(payments, market, errors);
			case PayoutsSettings payouts -> payouts(payouts, market, errors);
			case MessagingSettings messaging -> messaging(messaging, market, errors);
			default -> throw new IllegalArgumentException("Not a money or messaging section: " + content.section());
		}
	}

	// --- tax ---

	/**
	 * OPEN-QUESTION: P1.Y0-C Q6 and D6, https://github.com/zekariass/home-service/pull/109. The
	 * taxes themselves are the market's configuration (D6: configurable per country), ILLUSTRATIVE
	 * until an advisor confirms them; this checks their form: a code, a rate greater than 0 and at
	 * most 100 with at most 4 decimals ({@code rate_out_of_range}), and for PROVIDER_PAYOUTS a
	 * rounding mode ({@code rounding_required}) and no "included in price".
	 */
	private static void tax(TaxSettings tax, MarketSettingsRules.Market market, List<InputError> errors) {
		text(tax.seller().legalName(), 200, AT + "/seller/legalName", errors);
		String registration = tax.seller().taxRegistrationNumber();
		if (registration != null && !REGISTRATION_NUMBER.matcher(registration).matches()) {
			errors.add(new InputError(AT + "/seller/taxRegistrationNumber", INVALID));
		}
		if (tooMany(tax.taxes(), MAX_TAXES, AT + "/taxes", errors)) {
			return;
		}
		Set<String> codes = new HashSet<>();
		for (int i = 0; i < tax.taxes().size(); i++) {
			TaxSettings.MarketTax each = tax.taxes().get(i);
			String at = AT + "/taxes/" + i;
			code(TAX_CODE, each.code(), codes, at + "/code", errors);
			GeneralSettingsRules.checkTexts(each.names(), market.languages(), at + "/names", errors);
			if (!RATE.matcher(each.ratePercent()).matches()) {
				errors.add(new InputError(at + "/ratePercent", INVALID));
			}
			else {
				BigDecimal rate = new BigDecimal(each.ratePercent());
				// OPEN-QUESTION: P1.Y0-C Q6, https://github.com/zekariass/home-service/pull/109. Whether a
				// zero rate (a zero-rated or exempt supply) is a tax is open; placeholder: refused, an
				// untaxed supply simply has no tax.
				if (rate.signum() <= 0 || rate.compareTo(BigDecimal.valueOf(100)) > 0) {
					errors.add(new InputError(at + "/ratePercent", "rate_out_of_range"));
				}
			}
			if (each.appliesTo() == TaxSettings.AppliesTo.PROVIDER_PAYOUTS) {
				if (each.roundingMode() == null) {
					errors.add(new InputError(at + "/roundingMode", "rounding_required"));
				}
				if (each.includedInPrice()) {
					errors.add(new InputError(at + "/includedInPrice", INVALID));
				}
			}
		}
	}

	// --- invoice-numbering ---

	/**
	 * Numbers billing can render: one INVOICE and one CREDIT_NOTE series, each a prefix, a minimum
	 * number of digits (1 to 12) and a first number (1 to {@value #MAX_FIRST_NUMBER}), and the two
	 * prefixes such that no number of one series can be a number of the other (the longer prefix is
	 * not the shorter one followed by digits only; {@code duplicate_code}).
	 * <p>
	 * OPEN-QUESTION: P1.Y0-C Q7 and D6, https://github.com/zekariass/home-service/pull/109. The format
	 * is configurable per country (D6); gap rules, a restart per fiscal year and e-invoicing are not
	 * settled. Billing numbers documents from its own series today (seeded per market) and does not
	 * read this section yet, so {@code fixed_when_issued} (Q3) is billing's check when it does
	 * (Follow-ups).
	 */
	private static void numbering(InvoiceNumberingSettings numbering, List<InputError> errors) {
		List<InvoiceNumberingSettings.NumberSeries> series = numbering.series();
		if (series.size() != 2) {
			errors.add(new InputError(AT + "/series", INVALID));
			return;
		}
		Set<InvoiceNumberingSettings.Kind> kinds = EnumSet.noneOf(InvoiceNumberingSettings.Kind.class);
		for (int i = 0; i < series.size(); i++) {
			InvoiceNumberingSettings.NumberSeries each = series.get(i);
			String at = AT + "/series/" + i;
			if (!kinds.add(each.series())) {
				errors.add(new InputError(at + "/series", DUPLICATE));
			}
			if (!PREFIX.matcher(each.prefix()).matches()) {
				errors.add(new InputError(at + "/prefix", INVALID));
			}
			if (each.minimumDigits() < 1 || each.minimumDigits() > 12) {
				errors.add(new InputError(at + "/minimumDigits", INVALID));
			}
			if (each.firstNumber() < 1 || each.firstNumber() > MAX_FIRST_NUMBER) {
				errors.add(new InputError(at + "/firstNumber", INVALID));
			}
		}
		if (overlapping(series.get(0).prefix(), series.get(1).prefix())) {
			errors.add(new InputError(AT + "/series/1/prefix", DUPLICATE));
		}
	}

	/** Whether a number of one prefix can also be a number of the other: prefix, then digits. */
	static boolean overlapping(String first, String second) {
		String shorter = (first.length() <= second.length()) ? first : second;
		String longer = (shorter == first) ? second : first;
		return longer.startsWith(shorter) && longer.substring(shorter.length()).chars().allMatch(Character::isDigit);
	}

	// --- payments ---

	/**
	 * Gateways of this cell's PAYMENT_GATEWAY adapters with secret references, and methods with their
	 * routes to those gateways ({@code unknown_gateway}), as billing's payment methods need them:
	 * a name, a countdown for APPROVE_ON_PHONE methods only, and limits in the market's currency
	 * with its exact decimals ({@code currency_mismatch}), the minimum not above the maximum.
	 * <p>
	 * OPEN-QUESTION: P1.Y0-C Q11, https://github.com/zekariass/home-service/pull/109. Failover
	 * thresholds are billing's (set with the gateway contracts). Fees are absorbed (checkout Q5,
	 * accepted), so {@code feeTreatment} PASSED_ON is {@code not_supported}.
	 */
	private void payments(PaymentsSettings payments, MarketSettingsRules.Market market, List<InputError> errors) {
		if (payments.feeTreatment() == PaymentsSettings.FeeTreatment.PASSED_ON) {
			errors.add(new InputError(AT + "/feeTreatment", "not_supported"));
		}
		Set<String> gateways = new HashSet<>();
		boolean gatewaysChecked = !tooMany(payments.gateways(), MAX_GATEWAYS, AT + "/gateways", errors);
		if (gatewaysChecked) {
			for (int i = 0; i < payments.gateways().size(); i++) {
				PaymentsSettings.PaymentGateway gateway = payments.gateways().get(i);
				String at = AT + "/gateways/" + i;
				code(CODE, gateway.code(), gateways, at + "/code", errors);
				adapter(gateway.adapter(), IntegrationAdapters.Kind.PAYMENT_GATEWAY, null, at + "/adapter", errors);
				secret(gateway.credentials(), market, at + "/credentials", errors);
				if (gateway.webhookSigningSecret() != null) {
					secret(gateway.webhookSigningSecret(), market, at + "/webhookSigningSecret", errors);
				}
			}
		}
		if (tooMany(payments.methods(), MAX_METHODS, AT + "/methods", errors)) {
			return;
		}
		Set<String> methods = new HashSet<>();
		for (int i = 0; i < payments.methods().size(); i++) {
			method(payments.methods().get(i), gatewaysChecked ? gateways : null, methods, market, AT + "/methods/" + i,
					errors);
		}
	}

	/** {@code gateways} null: the gateway list was refused, so routes are not checked against it. */
	private void method(PaymentsSettings.PaymentMethodSetting method, @Nullable Set<String> gateways, Set<String> methods,
			MarketSettingsRules.Market market, String at, List<InputError> errors) {
		code(CODE, method.code(), methods, at + "/code", errors);
		if (method.names().isEmpty()) {
			errors.add(new InputError(at + "/names", INVALID));
		}
		GeneralSettingsRules.checkTexts(method.names(), market.languages(), at + "/names", errors);
		if (method.iconUrl() != null && !isHttpsUrl(method.iconUrl())) {
			errors.add(new InputError(at + "/iconUrl", INVALID));
		}
		Integer timeout = method.customerActionTimeoutSeconds();
		boolean onPhone = method.customerAction() == PaymentsSettings.CustomerAction.APPROVE_ON_PHONE;
		if (onPhone != (timeout != null) || (timeout != null && timeout < 1)) {
			errors.add(new InputError(at + "/customerActionTimeoutSeconds", INVALID));
		}
		BigDecimal minimum = amount(method.minimumAmount(), market, at + "/minimumAmount", errors);
		BigDecimal maximum = amount(method.maximumAmount(), market, at + "/maximumAmount", errors);
		if (minimum != null && maximum != null && minimum.compareTo(maximum) > 0) {
			errors.add(new InputError(at + "/maximumAmount", INVALID));
		}
		List<PaymentsSettings.PaymentRoute> routes = method.routes();
		if (routes.isEmpty()) {
			errors.add(new InputError(at + "/routes", INVALID));
		}
		if (tooMany(routes, MAX_ROUTES, at + "/routes", errors)) {
			return;
		}
		Set<String> routed = new HashSet<>();
		for (int k = 0; k < routes.size(); k++) {
			PaymentsSettings.PaymentRoute route = routes.get(k);
			String routeAt = at + "/routes/" + k;
			if (gateways != null && !gateways.contains(route.gateway())) {
				errors.add(new InputError(routeAt + "/gateway", "unknown_gateway"));
			}
			else if (!routed.add(route.gateway())) {
				errors.add(new InputError(routeAt + "/gateway", DUPLICATE));
			}
			if (route.gatewayMethod() != null && !GATEWAY_METHOD.matcher(route.gatewayMethod()).matches()) {
				errors.add(new InputError(routeAt + "/gatewayMethod", INVALID));
			}
		}
	}

	/** A positive amount in the market's currency with exactly its decimals; null if absent or refused. */
	private @Nullable BigDecimal amount(PaymentsSettings.@Nullable PaymentAmount amount, MarketSettingsRules.Market market,
			String at, List<InputError> errors) {
		if (amount == null) {
			return null;
		}
		Optional<CurrencyDefinition> currency = this.currencies.find(amount.currency());
		if (currency.isEmpty()) {
			errors.add(new InputError(at + "/currency", "unknown_currency"));
			return null;
		}
		if (!amount.currency().equals(market.defaultCurrency())) {
			errors.add(new InputError(at + "/currency", "currency_mismatch"));
			return null;
		}
		if (!AMOUNT.matcher(amount.amount()).matches()) {
			errors.add(new InputError(at + "/amount", INVALID));
			return null;
		}
		BigDecimal value = new BigDecimal(amount.amount());
		if (value.scale() != currency.get().exponent() || value.signum() <= 0) {
			errors.add(new InputError(at + "/amount", INVALID));
			return null;
		}
		return value;
	}

	// --- payouts ---

	/**
	 * Channels of this cell's PAYOUT_CHANNEL adapters; a channel has credentials unless it is a
	 * BANK_FILE (the file is uploaded to the bank by finance). Payout schedules and limits are the
	 * ledger's (P1.F), not this section's.
	 */
	private void payouts(PayoutsSettings payouts, MarketSettingsRules.Market market, List<InputError> errors) {
		if (tooMany(payouts.channels(), MAX_CHANNELS, AT + "/channels", errors)) {
			return;
		}
		Set<String> codes = new HashSet<>();
		for (int i = 0; i < payouts.channels().size(); i++) {
			PayoutsSettings.PayoutChannel channel = payouts.channels().get(i);
			String at = AT + "/channels/" + i;
			code(CODE, channel.code(), codes, at + "/code", errors);
			GeneralSettingsRules.checkTexts(channel.names(), market.languages(), at + "/names", errors);
			adapter(channel.adapter(), IntegrationAdapters.Kind.PAYOUT_CHANNEL, null, at + "/adapter", errors);
			if (channel.credentials() != null) {
				secret(channel.credentials(), market, at + "/credentials", errors);
			}
			else if (channel.kind() != PayoutsSettings.Kind.BANK_FILE) {
				errors.add(new InputError(at + "/credentials", INVALID));
			}
		}
	}

	// --- messaging ---

	/**
	 * Senders of this cell's MESSAGING adapters that send on their channel, each sender ID in its
	 * channel's form (an SMS sender ID or number, a WhatsApp number, an email address, a Telegram
	 * bot name).
	 * <p>
	 * OPEN-QUESTION: P1.Y0-C Q16, https://github.com/zekariass/home-service/pull/109 (accepted: one
	 * sender per channel): at most one ENABLED sender per channel ({@code duplicate_code}), no
	 * failover between providers; the SMS budget per market is not modelled here.
	 */
	private void messaging(MessagingSettings messaging, MarketSettingsRules.Market market, List<InputError> errors) {
		if (tooMany(messaging.senders(), MAX_SENDERS, AT + "/senders", errors)) {
			return;
		}
		Set<MessagingSettings.Channel> enabled = EnumSet.noneOf(MessagingSettings.Channel.class);
		for (int i = 0; i < messaging.senders().size(); i++) {
			MessagingSettings.MessagingSender sender = messaging.senders().get(i);
			String at = AT + "/senders/" + i;
			adapter(sender.adapter(), IntegrationAdapters.Kind.MESSAGING, sender.channel(), at + "/adapter", errors);
			if (sender.senderId() != null && !senderPattern(sender.channel()).matcher(sender.senderId()).matches()) {
				errors.add(new InputError(at + "/senderId", INVALID));
			}
			secret(sender.credentials(), market, at + "/credentials", errors);
			if (sender.enabled() && !enabled.add(sender.channel())) {
				errors.add(new InputError(at + "/channel", DUPLICATE));
			}
		}
	}

	private static Pattern senderPattern(MessagingSettings.Channel channel) {
		return switch (channel) {
			case SMS -> SMS_SENDER;
			case WHATSAPP -> E164;
			case EMAIL -> EMAIL_SENDER;
			case TELEGRAM -> TELEGRAM_SENDER;
			case PUSH -> PUSH_SENDER;
		};
	}

	// --- shared checks ---

	/** An adapter of this cell, of this kind, sending on {@code channel} when one is given. */
	private void adapter(String code, IntegrationAdapters.Kind kind, MessagingSettings.@Nullable Channel channel,
			String at, List<InputError> errors) {
		if (!CODE.matcher(code).matches()) {
			errors.add(new InputError(at, INVALID));
			return;
		}
		Optional<IntegrationAdapters.Adapter> adapter = this.adapters.find(code);
		if (adapter.isEmpty()) {
			errors.add(new InputError(at, "unknown_adapter"));
		}
		else if (adapter.get().kind() != kind || (channel != null && !adapter.get().channels().contains(channel))) {
			errors.add(new InputError(at, "adapter_kind_mismatch"));
		}
	}

	/**
	 * A secret reference inside the market's namespace (SECRETS): {@code markets/<code>/} and no
	 * empty, {@code .} or {@code ..} segment ({@code secret_outside_market}), then the contract's
	 * shape ({@code invalid}).
	 */
	static void secret(SecretReference secret, MarketSettingsRules.Market market, String at, List<InputError> errors) {
		String name = secret.secretName();
		String namespace = "markets/" + market.code().toLowerCase(Locale.ROOT) + "/";
		if (!name.startsWith(namespace) || List.of(name.substring(namespace.length()).split("/", -1))
			.stream()
			.anyMatch(segment -> segment.isEmpty() || segment.equals(".") || segment.equals(".."))) {
			errors.add(new InputError(at + "/secretName", "secret_outside_market"));
		}
		else if (!SECRET_NAME.matcher(name).matches()) {
			errors.add(new InputError(at + "/secretName", INVALID));
		}
		if (secret.keyId() != null && !KEY_ID.matcher(secret.keyId()).matches()) {
			errors.add(new InputError(at + "/keyId", INVALID));
		}
	}

	/**
	 * Every string of the content that looks like a credential, at its pointer. A secret reference's
	 * {@code keyId} may be a UUID: it identifies a key, it is not one.
	 */
	static void secretLike(@Nullable Object value, String at, List<InputError> errors) {
		if (value instanceof String text) {
			if (looksLikeSecret(text, !at.endsWith("/keyId"))) {
				errors.add(new InputError(at, "looks_like_secret"));
			}
		}
		else if (value instanceof List<?> list) {
			for (int i = 0; i < list.size(); i++) {
				secretLike(list.get(i), at + "/" + i, errors);
			}
		}
		else if (value instanceof Record record) {
			for (RecordComponent component : record.getClass().getRecordComponents()) {
				secretLike(read(component, record), at + "/" + component.getName(), errors);
			}
		}
	}

	/** Whether the text holds a credential-like run or, if {@code uuids}, a UUID (see the class). */
	static boolean looksLikeSecret(String text, boolean uuids) {
		Matcher run = SECRET_LIKE.matcher(text);
		while (run.find()) {
			String token = run.group();
			if (token.chars().anyMatch(Character::isLetter) && token.chars().anyMatch(Character::isDigit)) {
				return true;
			}
		}
		Matcher longRun = LONG_KEY_LIKE.matcher(text);
		while (longRun.find()) {
			String token = longRun.group();
			if (token.chars().anyMatch(Character::isUpperCase) && token.chars().anyMatch(Character::isLowerCase)
					&& token.chars().anyMatch(Character::isDigit)) {
				return true;
			}
		}
		return uuids && UUID_LIKE.matcher(text).find();
	}

	private static @Nullable Object read(RecordComponent component, Record record) {
		try {
			return component.getAccessor().invoke(record);
		}
		catch (IllegalAccessException | InvocationTargetException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * An absolute {@code https} URL with a host and no user info, query or fragment (where keys
	 * leak, for example {@code ?key=}). Its host and path are checked like every other string
	 * ({@link #secretLike}), strictly: a content-hashed file name such as
	 * {@code wallet.3f9a2b7c1d4e5f6a7b8c9d0e.svg} is refused too. No server fetches it; one that ever
	 * does needs an SSRF check first.
	 */
	private static boolean isHttpsUrl(String value) {
		if (value.length() > MAX_URL_LENGTH) {
			return false;
		}
		try {
			URI uri = new URI(value);
			return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
					&& uri.getRawQuery() == null && uri.getRawFragment() == null;
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

	private static void text(String value, int maxLength, String at, List<InputError> errors) {
		if (value.isBlank() || value.length() > maxLength) {
			errors.add(new InputError(at, INVALID));
		}
	}

	private static void code(Pattern pattern, String code, Set<String> seen, String at, List<InputError> errors) {
		if (!pattern.matcher(code).matches()) {
			errors.add(new InputError(at, INVALID));
		}
		else if (!seen.add(code)) {
			errors.add(new InputError(at, DUPLICATE));
		}
	}

	private static boolean tooMany(List<?> list, int max, String at, List<InputError> errors) {
		if (list.size() > max) {
			errors.add(new InputError(at, INVALID));
			return true;
		}
		return false;
	}

}
