package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.money.Money;

/**
 * What a pay result hands to the earning (P1.F1 passes it to the ledger's {@code NewEarning}): the
 * source key, the pay-rule version and a total its lines add up to.
 */
class PayResultTests {

	static final UUID ASSIGNMENT = UUID.fromString("01a2a257-0000-7000-8000-0000000000a1");

	@Test
	void theEarningRecordsThePayRuleVersionAndIsKeyedByTheAssignment() {
		PayResult result = result(Money.of("60.00", "ETB"));

		assertThat(result.payRuleVersion()).isEqualTo("ledger.pay-book/standard/3");
		assertThat(result.sourceKey()).isEqualTo("assignment:01a2a257-0000-7000-8000-0000000000a1:pay");
	}

	@Test
	void theLinesMustAddUpToTheTotal() {
		assertThatIllegalArgumentException().isThrownBy(() -> result(Money.of("61.00", "ETB")));
	}

	@Test
	void itsTextHasNoAmounts() {
		assertThat(result(Money.of("60.00", "ETB")).toString()).doesNotContain("60");
	}

	private static PayResult result(Money total) {
		PayLine line = new PayLine("standard-hourly", PayRuleType.HOURLY_RATE, Money.of("60.00", "ETB"),
				Money.of("60.00", "ETB"), java.time.Duration.ofHours(1), null, null);
		return new PayResult(ASSIGNMENT, IllustrativePayBooks.VERSION, PayOutcome.COMPLETED, false, List.of(line), total,
				false);
	}

}
