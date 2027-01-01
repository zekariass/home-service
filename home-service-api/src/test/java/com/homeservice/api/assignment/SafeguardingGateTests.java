package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.assignment.SafeguardingClearanceSource.Verdict;
import com.homeservice.api.catalogue.CatalogueService;

/**
 * The safeguarding gate fails closed (support.yaml MODULE DEPENDENCIES, FAIL CLOSED): without a
 * source nobody has the meet-and-greet; a source that throws, or leaves a provider out, clears
 * nobody it did not answer for.
 */
class SafeguardingGateTests {

	static final UUID FIRST = UUID.fromString("01a2b000-0000-7000-8000-00000005a001");

	static final UUID SECOND = UUID.fromString("01a2b000-0000-7000-8000-00000005a002");

	@Test
	void withoutASourceNobodyIsCleared() {
		SafeguardingGate gate = gate(null);

		assertThat(gate.verdicts("child-minding", "enhanced-safeguarding", UUID.randomUUID(), false, List.of(FIRST)))
			.containsEntry(FIRST, Verdict.MEET_AND_GREET_NOT_RECORDED);
		assertThat(gate.cleared("child-minding", "enhanced-safeguarding", UUID.randomUUID(), false, FIRST)).isFalse();
	}

	@Test
	void aSourceThatThrowsClearsNobody() {
		SafeguardingGate gate = gate((service, tier, household, placement, providers) -> {
			throw new IllegalStateException("down");
		});

		assertThat(gate.verdicts("child-minding", "enhanced-safeguarding", UUID.randomUUID(), false, List.of(FIRST, SECOND)))
			.containsEntry(FIRST, Verdict.REQUIREMENT_NOT_MET)
			.containsEntry(SECOND, Verdict.REQUIREMENT_NOT_MET);
	}

	@Test
	void insideATransactionASourceThatThrowsFailsTheCaller() {
		IllegalStateException down = new IllegalStateException("down");
		SafeguardingGate gate = gate((service, tier, household, placement, providers) -> {
			throw down;
		});
		TransactionSynchronizationManager.setActualTransactionActive(true);
		try {
			assertThatThrownBy(() -> gate.cleared("child-minding", "enhanced-safeguarding", UUID.randomUUID(), false,
					FIRST)).as("the transaction is spoilt: the step fails, nothing is written").isSameAs(down);
		}
		finally {
			TransactionSynchronizationManager.setActualTransactionActive(false);
		}
	}

	@Test
	void aProviderTheSourceLeavesOutIsNotCleared() {
		SafeguardingGate gate = gate((service, tier, household, placement, providers) -> Map.of(FIRST, Verdict.CLEARED));

		assertThat(gate.verdicts("child-minding", "enhanced-safeguarding", UUID.randomUUID(), false, List.of(FIRST, SECOND)))
			.containsEntry(FIRST, Verdict.CLEARED)
			.containsEntry(SECOND, Verdict.REQUIREMENT_NOT_MET);
		assertThat(gate.cleared("child-minding", "enhanced-safeguarding", UUID.randomUUID(), false, SECOND)).isFalse();
	}

	@Test
	void aProviderHeldBackIsNotClearedForNewWorkOnly() {
		SafeguardingGate gate = gate(new SafeguardingClearanceSource() {

			@Override
			public Map<UUID, Verdict> verdicts(String serviceCode, String riskTierCode, @Nullable UUID customerId,
					boolean forPlacement, java.util.Collection<UUID> providerIds) {
				return Map.of(FIRST, Verdict.CLEARED, SECOND, Verdict.CLEARED);
			}

			@Override
			public java.util.Set<UUID> heldFromNewWork(java.util.Collection<UUID> providerIds) {
				return java.util.Set.of(FIRST);
			}

		});
		UUID household = UUID.randomUUID();

		assertThat(gate.verdictsForNewWork("child-minding", "enhanced-safeguarding", household, false,
				List.of(FIRST, SECOND)))
			.containsEntry(FIRST, Verdict.REQUIREMENT_NOT_MET)
			.containsEntry(SECOND, Verdict.CLEARED);
		assertThat(gate.cleared("child-minding", "enhanced-safeguarding", household, false, FIRST))
			.as("work already accepted is not affected (Q8)")
			.isTrue();
	}

	@Test
	void aSourceWithoutTheHoldHoldsEveryoneBackFromNewWork() {
		SafeguardingGate gate = gate((service, tier, household, placement, providers) -> Map.of(FIRST, Verdict.CLEARED));

		assertThat(gate.verdictsForNewWork("child-minding", "enhanced-safeguarding", UUID.randomUUID(), false,
				List.of(FIRST)))
			.as("the SPI's default fails closed")
			.containsEntry(FIRST, Verdict.REQUIREMENT_NOT_MET);
	}

	@Test
	void eachVerdictHasItsBlocker() {
		assertThat(SafeguardingGate.blocker(Verdict.CLEARED)).isNull();
		assertThat(SafeguardingGate.blocker(Verdict.MEET_AND_GREET_NOT_RECORDED))
			.isEqualTo(CandidateBlockerCode.MEET_AND_GREET_NOT_RECORDED);
		assertThat(SafeguardingGate.blocker(Verdict.REQUIREMENT_NOT_MET))
			.isEqualTo(CandidateBlockerCode.SAFEGUARDING_REQUIREMENT_NOT_MET);
	}

	private static SafeguardingGate gate(@Nullable SafeguardingClearanceSource source) {
		StaticListableBeanFactory beans = new StaticListableBeanFactory();
		if (source != null) {
			beans.addBean("source", source);
		}
		return new SafeguardingGate(beans.getBeanProvider(SafeguardingClearanceSource.class),
				org.mockito.Mockito.mock(MarketSettings.class), org.mockito.Mockito.mock(CatalogueService.class));
	}

}
