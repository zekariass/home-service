package com.homeservice.api.ledger.payrules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.ledger.payrules.PayBook.Conditions;
import com.homeservice.api.ledger.payrules.PayBook.PaidTime;
import com.homeservice.api.ledger.payrules.PayBook.Rule;
import com.homeservice.api.ledger.payrules.PayBook.ShareBasis;
import com.homeservice.api.ledger.payrules.PayRuleType.Stage;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.MoneyRounding;

import tools.jackson.databind.JsonNode;

/**
 * Reads and validates pay-book content (schema version 1), in the format documented on
 * {@link PayRuleType}. The same reader validates a draft (through the config type's validator)
 * and reads a stored version for evaluation, so what can be published can always be evaluated.
 * <p>
 * Problems are reported with the JSON Pointer of the value, in words an Admin user can act on,
 * and every problem in the content is reported at once.
 */
final class PayBookContent {

	/** The content format this code reads. */
	static final int SCHEMA_VERSION = 1;

	/** The most decimal places a rate, percentage or multiplier may have. */
	static final int MAX_DECIMALS = 4;

	/** The longest paid-time step. */
	static final Duration MAX_PAID_TIME_STEP = Duration.ofHours(24);

	private static final Pattern DECIMAL = Pattern.compile("\\d{1,15}(\\.\\d+)?");

	private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

	private static final Pattern RULE_ID = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	private static final int MAX_RULE_ID_LENGTH = 64;

	private static final Pattern CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,99}");

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static final Set<String> CONDITIONS = Set.of("jobTypes", "skills", "certificationLevels");

	private static final Map<PayRuleType, Set<String>> RULE_PROPERTIES = new EnumMap<>(PayRuleType.class);

	static {
		RULE_PROPERTIES.put(PayRuleType.HOURLY_RATE, Set.of("rate"));
		RULE_PROPERTIES.put(PayRuleType.SHIFT_RATE, Set.of("amount"));
		RULE_PROPERTIES.put(PayRuleType.PER_JOB, Set.of("amount"));
		RULE_PROPERTIES.put(PayRuleType.COMMISSION_PERCENTAGE, Set.of("percent"));
		RULE_PROPERTIES.put(PayRuleType.HOLIDAY_MULTIPLIER, Set.of("multiplier"));
		RULE_PROPERTIES.put(PayRuleType.ALLOWANCE, Set.of("amount"));
		RULE_PROPERTIES.put(PayRuleType.LATE_CANCELLATION_SHARE, Set.of("percent", "basis"));
	}

	private final CurrencyDefinitions currencies;

	private final @Nullable String marketCurrency;

	private final List<String> problems = new ArrayList<>();

	private PayBookContent(CurrencyDefinitions currencies, @Nullable String marketCurrency) {
		this.currencies = currencies;
		this.marketCurrency = marketCurrency;
	}

	/**
	 * Every problem in {@code content} as a pay book, or none.
	 * @param marketCurrency the currency of the market the pay book is for, which its currency must
	 * be, or {@code null} if it cannot be confirmed (the market is not active, see
	 * {@link MarketCurrency}): that is a problem too
	 */
	static List<String> problems(ConfigContent content, CurrencyDefinitions currencies,
			@Nullable String marketCurrency) {
		PayBookContent reader = new PayBookContent(currencies, marketCurrency);
		reader.readBook(content.tree());
		return List.copyOf(reader.problems);
	}

	/**
	 * The pay book in {@code content}.
	 * @param marketCurrency the currency of the market the pay book is for, which its currency must
	 * be
	 * @param label the version, for the exception
	 * @throws InvalidPayBookException with every problem found
	 */
	static PayBook read(ConfigContent content, CurrencyDefinitions currencies, String marketCurrency,
			String label) {
		PayBookContent reader = new PayBookContent(currencies, marketCurrency);
		PayBook book = reader.readBook(content.tree());
		if (book == null || !reader.problems.isEmpty()) {
			throw new InvalidPayBookException(label, reader.problems);
		}
		return book;
	}

	private @Nullable PayBook readBook(JsonNode root) {
		if (!properties(root, "", Set.of("currency", "rounding", "rules"), Set.of("paidTime"))) {
			return null;
		}
		CurrencyDefinition currency = readCurrency(root);
		RoundingMode mode = null;
		BigDecimal increment = null;
		JsonNode rounding = root.get("rounding");
		if (rounding != null && properties(rounding, "/rounding", Set.of("mode", "increment"), Set.of())) {
			mode = roundingMode(rounding, "mode", "/rounding");
			increment = decimal(rounding, "increment", "/rounding", MAX_DECIMALS);
			if (increment != null && increment.signum() == 0) {
				problem("/rounding/increment", "must be greater than zero");
				increment = null;
			}
			if (currency != null && mode != null && increment != null) {
				try {
					MoneyRounding.toIncrement(currency, increment, mode);
				}
				catch (IllegalArgumentException ex) {
					problem("/rounding/increment", "must be a multiple of the minor unit of " + currency.code());
				}
			}
		}
		List<Rule> rules = readRules(root.get("rules"), currency, increment);
		PaidTime paidTime = readPaidTime(root.get("paidTime"), rules);
		if (!this.problems.isEmpty() || currency == null || mode == null || increment == null) {
			return null;
		}
		return new PayBook(currency.code(), mode, increment, paidTime, rules);
	}

	private @Nullable CurrencyDefinition readCurrency(JsonNode root) {
		String code = string(root, "currency", "");
		if (code == null) {
			return null;
		}
		if (!CURRENCY.matcher(code).matches()) {
			problem("/currency", "must be an ISO 4217 code of three capital letters, for example ETB");
			return null;
		}
		Optional<CurrencyDefinition> definition = this.currencies.find(code);
		if (definition.isEmpty()) {
			problem("/currency", code + " is not a configured currency");
			return null;
		}
		// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 9): a pay
		// book is refused unless it pays in its market's currency, so earnings never land in a
		// foreign-currency account of the market's ledger. Whether a market may ever pay in another
		// currency is the owner's to confirm. When the market's currency cannot be confirmed (the
		// market is not active), the pay book is refused too: fail closed.
		if (this.marketCurrency == null) {
			problem("/currency", "market currency not available (market not active)");
			return null;
		}
		if (!this.marketCurrency.equals(code)) {
			problem("/currency", "must be " + this.marketCurrency + ", the currency of the market");
			return null;
		}
		return definition.get();
	}

	private List<Rule> readRules(@Nullable JsonNode node, @Nullable CurrencyDefinition currency,
			@Nullable BigDecimal increment) {
		List<Rule> rules = new ArrayList<>();
		if (node == null) {
			return rules;
		}
		if (!node.isArray() || node.isEmpty()) {
			problem("/rules", "must be a list of at least one rule");
			return rules;
		}
		Set<String> ids = new HashSet<>();
		Map<Stage, String> unconditional = new EnumMap<>(Stage.class);
		for (int i = 0; i < node.size(); i++) {
			String path = "/rules/" + i;
			Rule rule = readRule(node.get(i), path, currency, increment);
			if (rule == null) {
				continue;
			}
			if (!ids.add(rule.id())) {
				problem(path + "/id", "'" + rule.id() + "' is the ID of another rule; rule IDs must be unique");
			}
			Stage stage = rule.type().stage();
			String shadowing = unconditional.get(stage);
			if (shadowing != null && stage != Stage.ALLOWANCE) {
				problem(path, "rule '" + rule.id() + "' can never apply: rule '" + shadowing + "' before it applies to "
						+ "every assignment, and only the first matching " + stageName(stage) + " applies");
			}
			if (rule.when().equals(Conditions.ANY)) {
				unconditional.putIfAbsent(stage, rule.id());
			}
			rules.add(rule);
		}
		if (rules.size() == node.size() && rules.stream().noneMatch(rule -> rule.type().stage() == Stage.BASE)) {
			problem("/rules", "must have at least one base pay rule (HOURLY_RATE, SHIFT_RATE, PER_JOB or "
					+ "COMMISSION_PERCENTAGE)");
		}
		return rules;
	}

	private @Nullable Rule readRule(JsonNode node, String path, @Nullable CurrencyDefinition currency,
			@Nullable BigDecimal increment) {
		if (!node.isObject()) {
			problem(path, "must be an object");
			return null;
		}
		if (node.get("type") == null) {
			problem(path + "/type", "is required");
			return null;
		}
		PayRuleType type = choice(node, "type", path, PayRuleType.class, EnumSet.allOf(PayRuleType.class));
		if (type == null) {
			return null;
		}
		Set<String> required = new TreeSet<>(RULE_PROPERTIES.get(type));
		required.add("id");
		required.add("type");
		if (!properties(node, path, required, Set.of("when"))) {
			return null;
		}
		String id = string(node, "id", path);
		if (id != null && (!RULE_ID.matcher(id).matches() || id.length() > MAX_RULE_ID_LENGTH)) {
			problem(path + "/id", "must be lower-case kebab case of at most " + MAX_RULE_ID_LENGTH
					+ " characters, for example standard-hourly");
			id = null;
		}
		BigDecimal amount = null;
		BigDecimal factor = null;
		ShareBasis basis = null;
		switch (type) {
			case HOURLY_RATE -> amount = decimal(node, "rate", path, MAX_DECIMALS);
			case SHIFT_RATE, PER_JOB, ALLOWANCE -> amount = fixedAmount(node, path, currency, increment);
			case COMMISSION_PERCENTAGE -> factor = percent(node, path);
			case HOLIDAY_MULTIPLIER -> {
				factor = decimal(node, "multiplier", path, MAX_DECIMALS);
				if (factor != null && factor.compareTo(BigDecimal.ONE) < 0) {
					problem(path + "/multiplier", "must be at least 1");
					factor = null;
				}
			}
			case LATE_CANCELLATION_SHARE -> {
				factor = percent(node, path);
				basis = choice(node, "basis", path, ShareBasis.class, EnumSet.allOf(ShareBasis.class));
			}
		}
		Conditions when = Conditions.ANY;
		JsonNode whenNode = node.get("when");
		if (whenNode != null) {
			when = readConditions(whenNode, path + "/when");
		}
		boolean complete = id != null && when != null && switch (type) {
			case HOURLY_RATE, SHIFT_RATE, PER_JOB, ALLOWANCE -> amount != null;
			case COMMISSION_PERCENTAGE, HOLIDAY_MULTIPLIER -> factor != null;
			case LATE_CANCELLATION_SHARE -> factor != null && basis != null;
		};
		return complete ? new Rule(id, type, when, amount, factor, basis) : null;
	}

	private @Nullable Conditions readConditions(JsonNode node, String path) {
		int before = this.problems.size();
		if (!properties(node, path, Set.of(), CONDITIONS)) {
			return null;
		}
		if (node.isEmpty()) {
			problem(path, "must have at least one condition; leave 'when' out to match every assignment");
			return null;
		}
		Set<String> jobTypes = codes(node, "jobTypes", path);
		Set<String> skills = codes(node, "skills", path);
		Set<String> levels = codes(node, "certificationLevels", path);
		return (this.problems.size() == before) ? new Conditions(jobTypes, skills, levels) : null;
	}

	private @Nullable Set<String> codes(JsonNode node, String name, String path) {
		JsonNode list = node.get(name);
		if (list == null) {
			return null;
		}
		String at = path + "/" + name;
		if (!list.isArray() || list.isEmpty()) {
			problem(at, "must be a list of at least one code");
			return null;
		}
		Set<String> codes = new LinkedHashSet<>();
		boolean valid = true;
		for (int i = 0; i < list.size(); i++) {
			JsonNode value = list.get(i);
			if (!value.isString() || !CODE.matcher(value.asString()).matches()) {
				problem(at + "/" + i, "must be a code of 1 to 100 letters, digits, '.', '-', '_' or ':'");
				valid = false;
			}
			else if (!codes.add(value.asString())) {
				problem(at + "/" + i, "'" + value.asString() + "' is listed twice");
				valid = false;
			}
		}
		return valid ? codes : null;
	}

	private @Nullable PaidTime readPaidTime(@Nullable JsonNode node, List<Rule> rules) {
		boolean hourly = rules.stream().anyMatch(rule -> rule.type() == PayRuleType.HOURLY_RATE);
		if (node == null) {
			if (hourly) {
				problem("/paidTime", "is required because the pay book has an HOURLY_RATE rule");
			}
			return null;
		}
		if (!hourly) {
			problem("/paidTime", "is only allowed in a pay book with an HOURLY_RATE rule");
			return null;
		}
		if (!properties(node, "/paidTime", Set.of("step", "mode"), Set.of())) {
			return null;
		}
		RoundingMode mode = roundingMode(node, "mode", "/paidTime");
		Duration step = null;
		String text = string(node, "step", "/paidTime");
		if (text != null) {
			try {
				step = Duration.parse(text);
			}
			catch (DateTimeParseException ex) {
				problem("/paidTime/step", "must be an ISO-8601 duration, for example PT15M");
			}
			if (step != null && (step.compareTo(Duration.ofMinutes(1)) < 0 || step.compareTo(MAX_PAID_TIME_STEP) > 0
					|| step.toSecondsPart() != 0 || step.toNanosPart() != 0)) {
				problem("/paidTime/step", "must be whole minutes from PT1M to PT24H");
				step = null;
			}
		}
		return (step == null || mode == null) ? null : new PaidTime(step, mode);
	}

	/**
	 * A fixed amount: it must fit the currency and be a multiple of the pay book's rounding
	 * increment, because a fixed line is paid as configured, without rounding, and every line must
	 * be a multiple of the increment.
	 */
	private @Nullable BigDecimal fixedAmount(JsonNode node, String path, @Nullable CurrencyDefinition currency,
			@Nullable BigDecimal increment) {
		BigDecimal amount = decimal(node, "amount", path, CurrencyDefinition.MAX_EXPONENT);
		if (amount != null && currency != null && amount.stripTrailingZeros().scale() > currency.exponent()) {
			problem(path + "/amount", "has more decimal places than " + currency.code() + " allows");
			return null;
		}
		if (amount != null && increment != null && increment.signum() > 0
				&& amount.remainder(increment).signum() != 0) {
			problem(path + "/amount", "must be a multiple of the rounding increment " + increment.toPlainString());
			return null;
		}
		return amount;
	}

	private @Nullable BigDecimal percent(JsonNode node, String path) {
		BigDecimal percent = decimal(node, "percent", path, MAX_DECIMALS);
		if (percent != null && percent.compareTo(HUNDRED) > 0) {
			problem(path + "/percent", "must be from 0 to 100");
			return null;
		}
		return percent;
	}

	private @Nullable RoundingMode roundingMode(JsonNode node, String name, String path) {
		Set<RoundingMode> modes = EnumSet.allOf(RoundingMode.class);
		modes.remove(RoundingMode.UNNECESSARY);
		return choice(node, name, path, RoundingMode.class, modes);
	}

	// --- Values ---

	/**
	 * Whether {@code node} is an object with every required property and no others; reports the
	 * problems.
	 */
	private boolean properties(JsonNode node, String path, Set<String> required, Set<String> optional) {
		if (!node.isObject()) {
			problem(path.isEmpty() ? "/" : path, "must be an object");
			return false;
		}
		for (String name : new TreeSet<>(required)) {
			if (node.get(name) == null) {
				problem(path + "/" + name, "is required");
			}
		}
		for (String name : new TreeSet<>(node.propertyNames())) {
			if (!required.contains(name) && !optional.contains(name)) {
				problem(path + "/" + name, "is not a known property");
			}
		}
		return true;
	}

	private @Nullable String string(JsonNode node, String name, String path) {
		JsonNode value = node.get(name);
		if (value == null) {
			return null;
		}
		if (!value.isString()) {
			problem(path + "/" + name, "must be a string");
			return null;
		}
		return value.asString();
	}

	/** A non-negative decimal string with at most {@code maxDecimals} decimal places. */
	private @Nullable BigDecimal decimal(JsonNode node, String name, String path, int maxDecimals) {
		JsonNode value = node.get(name);
		if (value == null) {
			return null;
		}
		if (!value.isString() || !DECIMAL.matcher(value.asString()).matches()) {
			problem(path + "/" + name, "must be a non-negative decimal string, for example \"60.00\"");
			return null;
		}
		BigDecimal decimal = new BigDecimal(value.asString());
		if (decimal.scale() > maxDecimals) {
			problem(path + "/" + name, "must have at most " + maxDecimals + " decimal places");
			return null;
		}
		return decimal;
	}

	private <E extends Enum<E>> @Nullable E choice(JsonNode node, String name, String path, Class<E> type,
			Set<E> allowed) {
		String text = string(node, name, path);
		if (text == null) {
			return null;
		}
		for (E value : allowed) {
			if (value.name().equals(text)) {
				return value;
			}
		}
		problem(path + "/" + name,
				"must be one of " + String.join(", ", allowed.stream().map(Enum::name).sorted().toList()));
		return null;
	}

	private void problem(String pointer, String message) {
		this.problems.add(pointer + ": " + message);
	}

	private static String stageName(Stage stage) {
		return switch (stage) {
			case BASE -> "base pay rule";
			case HOLIDAY -> "holiday multiplier";
			case ALLOWANCE -> "allowance";
			case LATE_CANCELLATION -> "late-cancellation share";
		};
	}

}
