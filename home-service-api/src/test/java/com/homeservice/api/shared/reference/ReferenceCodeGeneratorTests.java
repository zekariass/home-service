package com.homeservice.api.shared.reference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class ReferenceCodeGeneratorTests {

	static final ReferenceCodeFormat ORDERS = ReferenceCodeFormat.withPrefix("OR");

	@Test
	void aFreeCodeIsReturnedOnTheFirstDraw() {
		List<ReferenceCode> checked = new ArrayList<>();

		ReferenceCode code = new ReferenceCodeGenerator(new Random(1)).next(ORDERS, candidate -> {
			checked.add(candidate);
			return false;
		});

		assertThat(checked).containsExactly(code);
		assertThat(code.prefix()).isEqualTo("OR");
	}

	@Test
	void aTakenCodeIsReplacedByANewDraw() {
		List<ReferenceCode> checked = new ArrayList<>();

		ReferenceCode code = new ReferenceCodeGenerator(new Random(1)).next(ORDERS, candidate -> {
			checked.add(candidate);
			return checked.size() <= 2;
		});

		assertThat(checked).hasSize(3).doesNotHaveDuplicates().endsWith(code);
	}

	@Test
	void allocationGivesUpAfterTheMaximumNumberOfDraws() {
		List<ReferenceCode> checked = new ArrayList<>();

		assertThatIllegalStateException().isThrownBy(() -> new ReferenceCodeGenerator(new Random(1)).next(ORDERS,
				candidate -> checked.add(candidate)))
			.withMessageContaining("No free OR reference code after " + ReferenceCodeGenerator.MAX_ATTEMPTS);
		assertThat(checked).hasSize(ReferenceCodeGenerator.MAX_ATTEMPTS);
	}

}
