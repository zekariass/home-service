package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.money.Money;

/**
 * The pay facts are the only input of an evaluation besides the pay book, so they decide what
 * can change pay. This test fails the build when a customer price, discount or similar input is
 * added to them (Design §10.8).
 */
class PayFactsTests {

	static final Instant START = Instant.parse("2031-03-04T06:00:00Z");

	@Test
	void theOnlyAmountInThePayFactsIsTheCommissionableAmount() {
		List<String> moneyComponents = Arrays.stream(PayFacts.class.getRecordComponents())
			.filter(component -> Money.class.isAssignableFrom(component.getType())
					|| component.getType().getName().contains("Money"))
			.map(RecordComponent::getName)
			.toList();

		assertThat(moneyComponents).containsExactly("commissionableAmount");
	}

	@Test
	void thePayFactsHaveNoCustomerPricingInput() {
		List<String> names = Arrays.stream(PayFacts.class.getRecordComponents())
			.map(component -> component.getName().toLowerCase(Locale.ROOT))
			.toList();

		assertThat(names).noneMatch(name -> name.contains("price") || name.contains("discount")
				|| name.contains("promotion") || name.contains("credit") || name.contains("surcharge")
				|| name.contains("invoice") || name.contains("customer"));
		assertThat(names).containsExactly("assignmentid", "jobtype", "skill", "certificationlevel", "start", "end",
				"zone", "outcome", "commissionableamount");
	}

	@Test
	void theWorkMustEndAfterItStarts() {
		assertThatIllegalArgumentException().isThrownBy(() -> PayFacts.of(UUID.randomUUID(), "cleaning.standard",
				"cleaner", null, START, START, ZoneId.of("Africa/Addis_Ababa"), PayOutcome.COMPLETED));
	}

	@Test
	void aCommissionableAmountIsNotNegative() {
		PayFacts facts = PayFacts.of(UUID.randomUUID(), "cleaning.standard", "cleaner", null, START,
				START.plusSeconds(3600), ZoneId.of("Africa/Addis_Ababa"), PayOutcome.COMPLETED);

		assertThatIllegalArgumentException()
			.isThrownBy(() -> facts.withCommissionableAmount(Money.of("-1.00", "ETB")));
	}

	@Test
	void codesAreCodesNotFreeText() {
		assertThatIllegalArgumentException().isThrownBy(() -> PayFacts.of(UUID.randomUUID(), "Deep clean, 3 rooms",
				"cleaner", null, START, START.plusSeconds(3600), ZoneId.of("Africa/Addis_Ababa"), PayOutcome.COMPLETED));
	}

}
