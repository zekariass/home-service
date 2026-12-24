package com.homeservice.api.pricing;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;

/**
 * The guard after the version store's lock ({@link PricingAdministration#checkUnchangedSince}):
 * the version approved must have the content the test run tested, and still supersede the
 * version the run compared it with. A race between the review's run and the lock is hard to
 * produce in an integration test, so the decision is tested here.
 */
class PricingAdministrationTests {

	static final ConfigVersionRef V1 = new ConfigVersionRef("pricing.price-book", "test-service", 1);

	static final ConfigVersionRef V2 = new ConfigVersionRef("pricing.price-book", "test-service", 2);

	static final ConfigVersionRef V3 = new ConfigVersionRef("pricing.price-book", "test-service", 3);

	static final String HASH = "a".repeat(64);

	/** A run of version 3 against version 2. */
	static final PriceTestRun RUN = new PriceTestRun(new PriceBookVersion(V3, HASH), V2, List.of());

	@Test
	void theVersionTestedAgainstTheSameSupersededVersionIsUnchanged() {
		assertThatCode(() -> PricingAdministration.checkUnchangedSince(RUN, V3, HASH, V2)).doesNotThrowAnyException();
	}

	@Test
	void otherContentIsAConflict() {
		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> PricingAdministration.checkUnchangedSince(RUN, V3, "b".repeat(64), V2))
			.withMessageContaining("changed while its price test cases ran");
	}

	@Test
	void anotherSupersededVersionIsAConflict() {
		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> PricingAdministration.checkUnchangedSince(RUN, V3, HASH, V1));
		assertThatExceptionOfType(ConfigVersionConflictException.class)
			.isThrownBy(() -> PricingAdministration.checkUnchangedSince(RUN, V3, HASH, null));
	}

}
