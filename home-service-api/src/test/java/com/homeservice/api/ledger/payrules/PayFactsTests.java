package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.money.Money;

/**
 * The pay facts are the only input of an evaluation besides the pay book, so they decide what
 * can change pay. These tests fail the build when a customer price, discount or any other amount
 * is added to them (Design §10.8).
 */
class PayFactsTests {

	static final Instant START = Instant.parse("2031-03-04T06:00:00Z");

	/** The only types a component may have: identities, codes, times and the outcome. */
	static final Set<Class<?>> NON_AMOUNT_TYPES = Set.of(UUID.class, String.class, Instant.class, ZoneId.class,
			PayOutcome.class);

	@Test
	void theOnlyAmountInThePayFactsIsTheCommissionableAmount() {
		Map<String, Class<?>> amounts = new java.util.TreeMap<>();
		for (RecordComponent component : PayFacts.class.getRecordComponents()) {
			if (!NON_AMOUNT_TYPES.contains(component.getType())) {
				amounts.put(component.getName(), component.getType());
			}
		}

		// Catches a Money, BigDecimal, Number, primitive or any new type, not only Money.
		assertThat(amounts).containsExactly(Map.entry("commissionableAmount", Money.class));
	}

	@Test
	void theOnlyTextComponentsAreCodes() {
		// A String could hold an amount ("amountDue": "1062.50"), so the String components are
		// listed by name: the job type, skill and certification level codes, nothing else.
		List<String> text = Arrays.stream(PayFacts.class.getRecordComponents())
			.filter(component -> component.getType() == String.class)
			.map(RecordComponent::getName)
			.toList();

		assertThat(text).containsExactly("jobType", "skill", "certificationLevel");
	}

	@Test
	void thePayFactsHaveNoCustomerPricingInput() {
		List<String> names = Arrays.stream(PayFacts.class.getRecordComponents())
			.map(component -> component.getName().toLowerCase(Locale.ROOT))
			.toList();

		assertThat(names).noneMatch(name -> name.contains("price") || name.contains("discount")
				|| name.contains("promotion") || name.contains("credit") || name.contains("surcharge")
				|| name.contains("invoice") || name.contains("customer"));
		assertThat(names).containsExactly("assignmentid", "occurrenceid", "jobtype", "skill", "certificationlevel",
				"start", "end", "zone", "outcome", "commissionableamount");
	}

	@Test
	void theWorkMustEndAfterItStarts() {
		assertThatIllegalArgumentException().isThrownBy(() -> PayFacts.of(UUID.randomUUID(), UUID.randomUUID(),
				"cleaning.standard", "cleaner", null, START, START, ZoneId.of("Africa/Addis_Ababa"),
				PayOutcome.COMPLETED));
	}

	@Test
	void aCommissionableAmountIsNotNegative() {
		assertThatIllegalArgumentException().isThrownBy(() -> facts().withCommissionableAmount(Money.of("-1.00", "ETB")));
	}

	@Test
	void codesAreCodesNotFreeText() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> PayFacts.of(UUID.randomUUID(), UUID.randomUUID(), "Deep clean, 3 rooms", "cleaner", null,
					START, START.plusSeconds(3600), ZoneId.of("Africa/Addis_Ababa"), PayOutcome.COMPLETED));
	}

	@Test
	void itsTextHasNoAmounts() {
		String text = facts().withCommissionableAmount(Money.of("1234.56", "ETB")).toString();

		assertThat(text).doesNotContain("1234").contains("commissionableAmount=<ETB>").contains("cleaning.standard");
	}

	private static PayFacts facts() {
		return PayFacts.of(UUID.fromString("01a2a257-0000-7000-8000-0000000000f1"),
				UUID.fromString("01a2a257-0000-7000-8000-0000000000f2"), "cleaning.standard", "cleaner", null, START,
				START.plusSeconds(3600), ZoneId.of("Africa/Addis_Ababa"), PayOutcome.COMPLETED);
	}

}
