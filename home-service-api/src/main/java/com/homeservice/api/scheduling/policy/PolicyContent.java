package com.homeservice.api.scheduling.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.scheduling.policy.PolicyTerms.Charge;
import com.homeservice.api.scheduling.policy.PolicyTerms.MoneyTerms;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import tools.jackson.databind.JsonNode;

/**
 * Reads and validates policy content (schema version 1), in the format documented on
 * {@link PolicyKind}. The same reader validates a draft (through each config type's validator)
 * and reads a stored version for evaluation.
 * <p>
 * <b>Currency checks.</b> With {@link CurrencyRules} (the config types' validators have them), it
 * also checks that the currency is configured, that it is the current market's currency, and that
 * the rounding step and every fixed amount fit its decimal places. Content that passes them can
 * be evaluated: nothing a maker and a checker approved fails later with a currency or rounding
 * error. The market's currency is checked only when the validator runs in a market scope for an
 * active market (P0.20 validates drafts and imports in the caller's market); otherwise
 * evaluation still refuses a price in another currency. Reading a stored version for evaluation
 * skips these checks, because evaluation checks the same things against the actual price.
 * <p>
 * <b>Bounds.</b> Every duration is at most {@link #MAX_DURATION} and a trial at most
 * {@link #MAX_DAYS} days: a technical limit against overflow and typos, not a business value. An
 * overtime step is at least {@link #MIN_STEP}, and the maximum a whole number of steps.
 * <p>
 * Problems are reported with the JSON Pointer of the value, in words an Admin user can act on,
 * and every problem in the content is reported at once.
 */
final class PolicyContent {

	/** The content format this code reads and writes. */
	static final int SCHEMA_VERSION = 1;

	/** The most decimal places an amount, percentage or rounding step may have. */
	static final int MAX_DECIMALS = 4;

	private static final Pattern PLAIN_DECIMAL = Pattern.compile("\\d{1,15}(\\.\\d+)?");

	private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	/** The longest duration any policy value may have (about ten years); a technical bound. */
	static final int MAX_DAYS = 3660;

	static final Duration MAX_DURATION = Duration.ofDays(MAX_DAYS);

	/** The shortest overtime step; a technical bound that keeps step arithmetic small. */
	static final Duration MIN_STEP = Duration.ofMinutes(1);

	private final List<String> problems = new ArrayList<>();

	private final @Nullable CurrencyRules rules;

	/** The definition of the content's currency, once read, when {@link #rules} are given. */
	private @Nullable CurrencyDefinition definition;

	private PolicyContent(@Nullable CurrencyRules rules) {
		this.rules = rules;
	}

	/**
	 * What the validator knows about currencies.
	 *
	 * @param currencies the configured currencies
	 * @param marketCurrency the current market's currency, if it is known where the validator runs
	 */
	record CurrencyRules(CurrencyDefinitions currencies, Supplier<Optional<String>> marketCurrency) {

		CurrencyRules {
			Objects.requireNonNull(currencies, "currencies");
			Objects.requireNonNull(marketCurrency, "marketCurrency");
		}

	}

	/** Every format problem in {@code content} as a policy of {@code kind}, without currency checks. */
	static List<String> problems(PolicyKind kind, ConfigContent content) {
		return read(kind, content, null).problems();
	}

	/** Every problem in {@code content} as a policy of {@code kind}, with the currency checks. */
	static List<String> problems(PolicyKind kind, ConfigContent content, CurrencyRules rules) {
		return read(kind, content, Objects.requireNonNull(rules, "rules")).problems();
	}

	/** A cancellation or rescheduling policy. */
	static NoticeChargePolicy noticeCharge(ConfigContent content, String label) {
		return (NoticeChargePolicy) require(read(PolicyKind.CANCELLATION, content, null), label);
	}

	static RefundPolicy refund(ConfigContent content, String label) {
		return (RefundPolicy) require(read(PolicyKind.REFUND, content, null), label);
	}

	static OvertimePolicy overtime(ConfigContent content, String label) {
		return (OvertimePolicy) require(read(PolicyKind.OVERTIME, content, null), label);
	}

	static ReplacementPolicy replacement(ConfigContent content, String label) {
		return (ReplacementPolicy) require(read(PolicyKind.REPLACEMENT, content, null), label);
	}

	private record Result(@Nullable Object value, List<String> problems) {

	}

	private static Object require(Result result, String label) {
		Object value = result.value();
		if (!result.problems().isEmpty() || value == null) {
			throw new InvalidPolicyException(label, result.problems());
		}
		return value;
	}

	private static Result read(PolicyKind kind, ConfigContent content, @Nullable CurrencyRules rules) {
		PolicyContent reader = new PolicyContent(rules);
		JsonNode root = content.tree();
		Object value = switch (kind) {
			case CANCELLATION, RESCHEDULING -> reader.readNoticeCharge(root);
			case REFUND -> reader.readRefund(root);
			case OVERTIME -> reader.readOvertime(root);
			case REPLACEMENT -> reader.readReplacement(root);
		};
		return new Result(reader.problems.isEmpty() ? value : null, List.copyOf(reader.problems));
	}

	// --- Kinds ---

	private @Nullable NoticeChargePolicy readNoticeCharge(JsonNode root) {
		properties(root, "", Set.of("currency", "rounding", "tiers", "afterStart"), Set.of());
		MoneyTerms money = readMoneyTerms(root);
		List<NoticeChargePolicy.Tier> tiers = new ArrayList<>();
		JsonNode tiersNode = root.get("tiers");
		if (tiersNode != null) {
			if (!tiersNode.isArray() || tiersNode.isEmpty()) {
				problem("/tiers", "must be a list of at least one tier");
			}
			else {
				for (int i = 0; i < tiersNode.size(); i++) {
					NoticeChargePolicy.Tier tier = readTier(tiersNode.get(i), "/tiers/" + i);
					if (tier != null) {
						tiers.add(tier);
					}
				}
				checkTierOrder(tiers, tiersNode.size());
			}
		}
		NoticeChargePolicy.Rule afterStart = null;
		JsonNode afterStartNode = root.get("afterStart");
		if (afterStartNode != null
				&& properties(afterStartNode, "/afterStart", Set.of("charge", "providerCompensated"), Set.of())) {
			Charge charge = readCharge(afterStartNode.get("charge"), "/afterStart/charge");
			Boolean compensated = bool(afterStartNode, "providerCompensated", "/afterStart");
			checkCompensation(charge, compensated, "/afterStart");
			if (charge != null && compensated != null) {
				afterStart = new NoticeChargePolicy.Rule(charge, compensated);
			}
		}
		return (money == null || afterStart == null || !this.problems.isEmpty()) ? null
				: new NoticeChargePolicy(money, tiers, afterStart);
	}

	private NoticeChargePolicy.@Nullable Tier readTier(JsonNode node, String path) {
		if (!properties(node, path, Set.of("minNotice", "charge", "providerCompensated"), Set.of())) {
			return null;
		}
		Duration minNotice = duration(node, "minNotice", path);
		Charge charge = readCharge(node.get("charge"), path + "/charge");
		Boolean compensated = bool(node, "providerCompensated", path);
		checkCompensation(charge, compensated, path);
		return (minNotice == null || charge == null || compensated == null) ? null
				: new NoticeChargePolicy.Tier(minNotice, charge, compensated);
	}

	private void checkTierOrder(List<NoticeChargePolicy.Tier> tiers, int expected) {
		if (tiers.size() != expected) {
			return;
		}
		for (int i = 1; i < tiers.size(); i++) {
			if (tiers.get(i).minNotice().compareTo(tiers.get(i - 1).minNotice()) >= 0) {
				problem("/tiers/" + i + "/minNotice", "tiers must be ordered from the longest notice to the shortest, "
						+ "each shorter than the one before");
			}
		}
		if (!tiers.getLast().minNotice().isZero()) {
			problem("/tiers/" + (tiers.size() - 1) + "/minNotice",
					"the last tier must have a minNotice of PT0S, so that every notice is covered");
		}
	}

	private void checkCompensation(@Nullable Charge charge, @Nullable Boolean compensated, String path) {
		if (charge instanceof Charge.NotAllowed && Boolean.TRUE.equals(compensated)) {
			problem(path + "/providerCompensated", "must be false when the charge is NOT_ALLOWED");
		}
	}

	private @Nullable RefundPolicy readRefund(JsonNode root) {
		properties(root, "", Set.of("currency", "rounding", "cases"), Set.of());
		MoneyTerms money = readMoneyTerms(root);
		Map<RefundCase, RefundPolicy.Rule> rules = new EnumMap<>(RefundCase.class);
		JsonNode cases = root.get("cases");
		Set<String> caseNames = new TreeSet<>();
		for (RefundCase refundCase : RefundCase.values()) {
			caseNames.add(refundCase.name());
		}
		if (cases != null && properties(cases, "/cases", caseNames, Set.of())) {
			for (RefundCase refundCase : RefundCase.values()) {
				JsonNode node = cases.get(refundCase.name());
				if (node != null) {
					RefundPolicy.Rule rule = readRefundRule(node, "/cases/" + refundCase.name(), refundCase);
					if (rule != null) {
						rules.put(refundCase, rule);
					}
				}
			}
		}
		return (money == null || rules.size() != RefundCase.values().length || !this.problems.isEmpty()) ? null
				: new RefundPolicy(money, rules);
	}

	private RefundPolicy.@Nullable Rule readRefundRule(JsonNode node, String path, RefundCase refundCase) {
		if (!node.isObject()) {
			problem(path, "must be an object");
			return null;
		}
		RefundRuleType type = choice(node, "rule", path, RefundRuleType.class, refundCase.allowedRules());
		if (type == null) {
			properties(node, path, Set.of("rule"), Set.of("percent"));
			return null;
		}
		if (type == RefundRuleType.PERCENTAGE_OF_PAID) {
			properties(node, path, Set.of("rule", "percent"), Set.of());
			BigDecimal percent = percent(node, path);
			return (percent == null) ? null : new RefundPolicy.Rule(type, percent);
		}
		properties(node, path, Set.of("rule"), Set.of());
		return new RefundPolicy.Rule(type, null);
	}

	private @Nullable OvertimePolicy readOvertime(JsonNode root) {
		properties(root, "", Set.of("step", "maximumPerOccurrence"), Set.of());
		Duration step = duration(root, "step", "");
		if (step != null && step.compareTo(MIN_STEP) < 0) {
			problem("/step", "must be at least " + MIN_STEP);
			step = null;
		}
		Duration maximum = duration(root, "maximumPerOccurrence", "");
		if (step != null && maximum != null && !step.multipliedBy(maximum.dividedBy(step)).equals(maximum)) {
			problem("/maximumPerOccurrence", "must be a whole number of steps of " + step);
		}
		return (step == null || maximum == null || !this.problems.isEmpty()) ? null : new OvertimePolicy(step, maximum);
	}

	private @Nullable ReplacementPolicy readReplacement(JsonNode root) {
		properties(root, "", Set.of("currency", "rounding", "trialDays", "replacementWithin", "afterTrial"), Set.of());
		MoneyTerms money = readMoneyTerms(root);
		Integer trialDays = wholeNumber(root, "trialDays", "");
		if (trialDays != null && trialDays > MAX_DAYS) {
			problem("/trialDays", "must be at most " + MAX_DAYS);
			trialDays = null;
		}
		Duration within = duration(root, "replacementWithin", "");
		Charge afterTrial = readCharge(root.get("afterTrial"), "/afterTrial");
		return (money == null || trialDays == null || within == null || afterTrial == null
				|| !this.problems.isEmpty()) ? null : new ReplacementPolicy(money, trialDays, within, afterTrial);
	}

	// --- Shared parts ---

	private @Nullable MoneyTerms readMoneyTerms(JsonNode root) {
		String currency = text(root, "currency", "");
		if (currency != null && !CURRENCY.matcher(currency).matches()) {
			problem("/currency", "must be an ISO 4217 code of three upper-case letters, for example ETB");
			currency = null;
		}
		if (currency != null && this.rules != null) {
			Optional<CurrencyDefinition> known = this.rules.currencies().find(currency);
			if (known.isEmpty()) {
				problem("/currency", "is not a configured currency");
			}
			else {
				this.definition = known.get();
				String code = currency;
				this.rules.marketCurrency()
					.get()
					.filter(marketCurrency -> !marketCurrency.equals(code))
					.ifPresent(marketCurrency -> problem("/currency", "must be the market's currency, " + marketCurrency));
			}
		}
		JsonNode rounding = root.get("rounding");
		RoundingMode mode = null;
		BigDecimal increment = null;
		if (rounding != null && properties(rounding, "/rounding", Set.of("mode", "increment"), Set.of())) {
			Set<RoundingMode> modes = EnumSet.allOf(RoundingMode.class);
			modes.remove(RoundingMode.UNNECESSARY);
			mode = choice(rounding, "mode", "/rounding", RoundingMode.class, modes);
			increment = decimal(rounding, "increment", "/rounding");
			if (increment != null && increment.signum() == 0) {
				problem("/rounding/increment", "must be greater than zero");
				increment = null;
			}
			if (increment != null) {
				checkFitsCurrency(increment, "/rounding/increment", "is finer than the minor unit of");
			}
		}
		return (currency == null || mode == null || increment == null) ? null
				: new MoneyTerms(currency, mode, increment);
	}

	private @Nullable Charge readCharge(@Nullable JsonNode node, String path) {
		if (node == null) {
			return null;
		}
		if (!node.isObject()) {
			problem(path, "must be an object");
			return null;
		}
		ChargeType type = choice(node, "type", path, ChargeType.class, EnumSet.allOf(ChargeType.class));
		if (type == null) {
			properties(node, path, Set.of("type"), Set.of("percent", "amount"));
			return null;
		}
		return switch (type) {
			case FREE -> {
				properties(node, path, Set.of("type"), Set.of());
				yield new Charge.Free();
			}
			case NOT_ALLOWED -> {
				properties(node, path, Set.of("type"), Set.of());
				yield new Charge.NotAllowed();
			}
			case PERCENTAGE_OF_PRICE -> {
				properties(node, path, Set.of("type", "percent"), Set.of());
				BigDecimal percent = percent(node, path);
				yield (percent == null) ? null : new Charge.PercentageOfPrice(percent);
			}
			case FIXED -> {
				properties(node, path, Set.of("type", "amount"), Set.of());
				BigDecimal amount = decimal(node, "amount", path);
				if (amount != null) {
					checkFitsCurrency(amount, path + "/amount", "has more decimal places than");
				}
				yield (amount == null) ? null : new Charge.Fixed(amount);
			}
		};
	}

	/** The charge types of the content format. */
	enum ChargeType {

		FREE, NOT_ALLOWED, PERCENTAGE_OF_PRICE, FIXED

	}

	/** Reports a problem if {@code value} has more decimal places than the content's currency. */
	private void checkFitsCurrency(BigDecimal value, String path, String message) {
		CurrencyDefinition currency = this.definition;
		if (currency != null && value.stripTrailingZeros().scale() > currency.exponent()) {
			problem(path, message + " " + currency.code() + " (" + currency.exponent() + " decimal places)");
		}
	}

	// --- Values ---

	/**
	 * Checks that {@code node} is an object with every required property and no unknown one.
	 * @return whether it is an object
	 */
	private boolean properties(JsonNode node, String path, Set<String> required, Set<String> optional) {
		if (!node.isObject()) {
			problem(path, "must be an object");
			return false;
		}
		for (String name : new TreeSet<>(required)) {
			if (!node.has(name)) {
				problem(path + "/" + name, "is required");
			}
		}
		for (String name : node.propertyNames()) {
			if (!required.contains(name) && !optional.contains(name)) {
				problem(path + "/" + name, "is not a known property here");
			}
		}
		return true;
	}

	private @Nullable String text(JsonNode node, String name, String path) {
		JsonNode value = node.get(name);
		if (value == null) {
			return null;
		}
		if (!value.isString()) {
			problem(path + "/" + name, "must be a string");
			return null;
		}
		return value.stringValue();
	}

	private @Nullable Boolean bool(JsonNode node, String name, String path) {
		JsonNode value = node.get(name);
		if (value == null) {
			return null;
		}
		if (!value.isBoolean()) {
			problem(path + "/" + name, "must be true or false");
			return null;
		}
		return value.booleanValue();
	}

	private @Nullable Integer wholeNumber(JsonNode node, String name, String path) {
		JsonNode value = node.get(name);
		if (value == null) {
			return null;
		}
		if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
			problem(path + "/" + name, "must be a whole number, 0 or more");
			return null;
		}
		return value.intValue();
	}

	/** A non-negative ISO-8601 duration of at most {@link #MAX_DURATION}. */
	private @Nullable Duration duration(JsonNode node, String name, String path) {
		String text = text(node, name, path);
		if (text == null) {
			return null;
		}
		try {
			Duration duration = Duration.parse(text);
			if (duration.isNegative()) {
				problem(path + "/" + name, "must not be negative");
				return null;
			}
			if (duration.compareTo(MAX_DURATION) > 0) {
				problem(path + "/" + name, "must be at most " + MAX_DURATION + " (" + MAX_DAYS + " days)");
				return null;
			}
			return duration;
		}
		catch (DateTimeParseException ex) {
			problem(path + "/" + name, "must be an ISO-8601 duration, for example PT24H or PT30M");
			return null;
		}
	}

	/** A non-negative plain decimal string with at most {@link #MAX_DECIMALS} decimal places. */
	private @Nullable BigDecimal decimal(JsonNode node, String name, String path) {
		JsonNode value = node.get(name);
		if (value == null) {
			return null;
		}
		if (!value.isString() || !PLAIN_DECIMAL.matcher(value.stringValue()).matches()) {
			problem(path + "/" + name, "must be a decimal string of 0 or more, for example \"200.00\"");
			return null;
		}
		BigDecimal decimal = new BigDecimal(value.stringValue());
		if (decimal.scale() > MAX_DECIMALS) {
			problem(path + "/" + name, "must have at most " + MAX_DECIMALS + " decimal places");
			return null;
		}
		return decimal;
	}

	private @Nullable BigDecimal percent(JsonNode node, String path) {
		BigDecimal percent = decimal(node, "percent", path);
		if (percent != null && percent.compareTo(HUNDRED) > 0) {
			problem(path + "/percent", "must be from 0 to 100");
			return null;
		}
		return percent;
	}

	private <E extends Enum<E>> @Nullable E choice(JsonNode node, String name, String path, Class<E> type,
			Set<E> allowed) {
		String text = text(node, name, path);
		if (text == null) {
			return null;
		}
		for (E value : allowed) {
			if (value.name().equals(text)) {
				return value;
			}
		}
		problem(path + "/" + name, "must be one of " + allowed.stream().map(Enum::name).sorted().toList());
		return null;
	}

	private void problem(String path, String message) {
		this.problems.add((path.isEmpty() ? "/" : path) + ": " + Objects.requireNonNull(message));
	}

}
