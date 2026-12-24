package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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

	static final UUID OCCURRENCE = UUID.fromString("01a2a257-0000-7000-8000-0000000000b1");

	@Test
	void theEarningRecordsThePayRuleVersionAndIsKeyedByTheOccurrence() {
		PayResult result = result(Money.of("60.00", "ETB"), false);

		assertThat(result.payRuleVersion()).isEqualTo("ledger.pay-book/standard/3");
		assertThat(result.sourceKey())
			.isEqualTo("assignment:01a2a257-0000-7000-8000-0000000000a1:occurrence:01a2a257-0000-7000-8000-0000000000b1:pay")
			.hasSizeLessThanOrEqualTo(200);
	}

	@Test
	void twoShiftsOfOnePlacementAssignmentAreTwoEarnings() {
		// A live-out placement: one assignment, one shift per day (illustrative shift rate).
		Instant monday = Instant.parse("2031-03-03T05:00:00Z");
		PayResult first = shift(monday);
		PayResult second = shift(monday.plus(Duration.ofDays(1)));

		assertThat(first.assignmentId()).isEqualTo(second.assignmentId());
		assertThat(first.total()).isEqualTo(Money.of("450.00", "ETB")).isEqualTo(second.total());
		assertThat(first.sourceKey()).isNotEqualTo(second.sourceKey());
	}

	@Test
	void aPreviewHasNoEarningKeyOrPayRuleVersion() {
		PayResult preview = result(Money.of("60.00", "ETB"), true);

		assertThatIllegalStateException().isThrownBy(preview::sourceKey).withMessageContaining("preview");
		assertThatIllegalStateException().isThrownBy(preview::payRuleVersion);
		assertThat(preview.payBook()).isEqualTo(IllustrativePayBooks.VERSION);
	}

	@Test
	void theLinesMustAddUpToTheTotal() {
		assertThatIllegalArgumentException().isThrownBy(() -> result(Money.of("61.00", "ETB"), false));
	}

	@Test
	void itsTextAndItsLinesTextHaveNoAmounts() {
		PayResult result = result(Money.of("60.00", "ETB"), false);

		assertThat(result.toString()).doesNotContain("60").contains("ledger.pay-book/standard/3");
		assertThat(result.lines().getFirst().toString()).doesNotContain("60")
			.isEqualTo("PayLine[ruleId=standard-hourly, type=HOURLY_RATE, currency=ETB]");
	}

	private static PayResult shift(Instant start) {
		return IllustrativePayBooks.evaluate(IllustrativePayBooks.ETB_MIXED,
				PayFacts.of(ASSIGNMENT, UUID.nameUUIDFromBytes(start.toString().getBytes()), "placement.live-out",
						"nanny", null, start, start.plus(Duration.ofHours(9)), ZoneId.of("Africa/Addis_Ababa"),
						PayOutcome.COMPLETED),
				false);
	}

	private static PayResult result(Money total, boolean preview) {
		PayLine line = new PayLine("standard-hourly", PayRuleType.HOURLY_RATE, Money.of("60.00", "ETB"),
				Money.of("60.00", "ETB"), Duration.ofHours(1), null, null);
		return new PayResult(ASSIGNMENT, OCCURRENCE, IllustrativePayBooks.VERSION, PayOutcome.COMPLETED,
				LocalDate.of(2031, 3, 4), false, List.of(line), total, preview);
	}

}
