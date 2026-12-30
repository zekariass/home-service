package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.assignment.InvalidAssignmentInputException.InputError;
import com.homeservice.api.ledger.payrules.PayBookVersion;
import com.homeservice.api.ledger.payrules.PayFacts;
import com.homeservice.api.ledger.payrules.PayLine;
import com.homeservice.api.ledger.payrules.PayOutcome;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.ledger.payrules.PayRuleService;
import com.homeservice.api.ledger.payrules.PayRuleType;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * The pay an assignment stores (assignment.yaml PAY SHOWN UP FRONT; Q9, Q14): only pay in the
 * market's currency, aligned to its exponent, of the line types an offer may show, and not zero.
 * Everything else is refused as {@code pay_not_available}, never stored as it is.
 */
class AssignmentPayTests {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final Instant STARTS = Instant.parse("2033-05-03T07:00:00Z");

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final PayBookVersion BOOK = new PayBookVersion(new ConfigVersionRef("ledger.pay-book", "standard", 1),
			"0".repeat(64));

	final PayRuleService payRules = mock(PayRuleService.class);

	final MarketSettings markets = mock(MarketSettings.class);

	final UUID assignment = UuidV7.next();

	final UUID occurrence = UuidV7.next();

	AssignmentPay pay;

	@BeforeEach
	void setUp() {
		given(this.payRules.activeAt(anyString(), any())).willReturn(Optional.of(BOOK));
		given(this.markets.current()).willReturn(new MarketSettings.Current("ET", ADDIS_ABABA,
				new CurrencyDefinition("ETB", 2), null));
		this.pay = new AssignmentPay(this.payRules, this.markets);
	}

	@Test
	void alignedPayInTheMarketsCurrencyIsStored() {
		pays(line(PayRuleType.HOURLY_RATE, "160.00"), line(PayRuleType.ALLOWANCE, "40.00"));

		AssignmentPay.Evaluated evaluated = evaluate();

		assertThat(evaluated.pay().total()).isEqualTo(Money.of("200.00", "ETB"));
		assertThat(evaluated.lines()).extracting(line -> line.amount().amount().toPlainString())
			.containsExactly("160.00", "40.00");
	}

	@Test
	void payWithMoreDecimalsThanTheCurrencyHasIsRefused() {
		// A pay book whose rounding is finer than the currency's minor unit.
		pays(line(PayRuleType.HOURLY_RATE, "160.005"), line(PayRuleType.ALLOWANCE, "40.00"));

		assertThat(refused()).containsExactly(new InputError("/providerId", "pay_not_available"));
	}

	@Test
	void payInAnotherCurrencyIsRefused() {
		pays(line(PayRuleType.HOURLY_RATE, "160.00", "UGX"));

		assertThat(refused()).containsExactly(new InputError("/providerId", "pay_not_available"));
	}

	@Test
	void zeroPayIsRefused() {
		pays(line(PayRuleType.HOURLY_RATE, "0.00"));

		assertThat(refused()).containsExactly(new InputError("/providerId", "pay_not_available"));
	}

	@Test
	void aLineTypeAnOfferDoesNotShowIsRefused() {
		pays(line(PayRuleType.HOURLY_RATE, "160.00"), line(PayRuleType.COMMISSION_PERCENTAGE, "40.00"));

		assertThat(refused()).containsExactly(new InputError("/providerId", "pay_not_available"));
	}

	@Test
	void withoutAPayBookInForceNoPayIsShown() {
		given(this.payRules.activeAt(anyString(), any())).willReturn(Optional.empty());

		assertThat(refused()).containsExactly(new InputError("/providerId", "pay_not_available"));
	}

	private void pays(PayLine... lines) {
		Money total = Money.zero(lines[0].amount().currency());
		for (PayLine line : lines) {
			total = total.plus(line.amount());
		}
		PayResult result = new PayResult(this.assignment, this.occurrence, BOOK, PayOutcome.COMPLETED,
				LocalDate.of(2033, 5, 3), false, List.of(lines), total, false);
		given(this.payRules.evaluate(any(PayBookVersion.class), any(PayFacts.class))).willReturn(result);
	}

	private static PayLine line(PayRuleType type, String amount) {
		return line(type, amount, "ETB");
	}

	private static PayLine line(PayRuleType type, String amount, String currency) {
		return new PayLine("rule-" + type.name().toLowerCase(java.util.Locale.ROOT), type, Money.of(amount, currency),
				null, (type == PayRuleType.HOURLY_RATE) ? Duration.ofHours(2) : null, null, null);
	}

	private AssignmentPay.Evaluated evaluate() {
		return this.pay.evaluate("standard", this.assignment, this.occurrence, "house-cleaning.deep", "cleaner",
				"level-2", STARTS, STARTS.plus(Duration.ofHours(2)), ADDIS_ABABA, NOW);
	}

	private List<InputError> refused() {
		try {
			evaluate();
		}
		catch (InvalidAssignmentInputException ex) {
			return ex.errors();
		}
		throw new AssertionError("The pay was not refused");
	}

}
