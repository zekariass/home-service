package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.homeservice.api.assignment.AssignmentLifecycle.Context;

/**
 * Each guard of the assignment's table reads every input it names (assignment.yaml STATUS DOMAINS
 * "Assignment"): one input false is enough to refuse. The table's own test factory
 * ({@link AssignmentLifecycleIntegrationTest}) runs one failing context per guard through the
 * service; this checks the rest of the inputs.
 */
class AssignmentLifecycleTests {

	@Test
	void anOfferNeedsAnActiveHoldASettledApprovalAndAnOccurrenceThatAllowsIt() {
		assertThat(AssignmentLifecycle.OFFER_NOW.test(new Context(true, true, false, false, true))).isTrue();
		assertThat(AssignmentLifecycle.OFFER_NOW.test(new Context(false, true, false, true, true))).isFalse();
		assertThat(AssignmentLifecycle.OFFER_NOW.test(new Context(true, false, false, true, true))).isFalse();
		assertThat(AssignmentLifecycle.OFFER_NOW.test(new Context(true, true, true, true, true))).isFalse();
		assertThat(AssignmentLifecycle.OFFER_NOW.test(new Context(true, true, false, true, false))).isFalse();

		assertThat(AssignmentLifecycle.OFFER_DEFERRED.test(new Context(true, true, true, false, true))).isTrue();
		assertThat(AssignmentLifecycle.OFFER_DEFERRED.test(new Context(false, true, true, true, true))).isFalse();
		assertThat(AssignmentLifecycle.OFFER_DEFERRED.test(new Context(true, false, true, true, true))).isFalse();
		assertThat(AssignmentLifecycle.OFFER_DEFERRED.test(new Context(true, true, false, true, true))).isFalse();
		assertThat(AssignmentLifecycle.OFFER_DEFERRED.test(new Context(true, true, true, true, false))).isFalse();
	}

	@Test
	void anAcceptanceNeedsAnActiveHoldASettledApprovalTheWindowAndAnOccurrenceThatAllowsIt() {
		assertThat(AssignmentLifecycle.ACCEPTABLE.test(new Context(true, true, true, true, true))).isTrue();
		assertThat(AssignmentLifecycle.ACCEPTABLE.test(new Context(false, true, false, true, true))).isFalse();
		assertThat(AssignmentLifecycle.ACCEPTABLE.test(new Context(true, false, false, true, true))).isFalse();
		assertThat(AssignmentLifecycle.ACCEPTABLE.test(new Context(true, true, false, false, true))).isFalse();
		assertThat(AssignmentLifecycle.ACCEPTABLE.test(new Context(true, true, false, true, false))).isFalse();
	}

	@Test
	void aReleaseNeedsOnlyAnOccurrenceThatAllowsIt() {
		assertThat(AssignmentLifecycle.RELEASABLE.test(new Context(false, false, false, false, true))).isTrue();
		assertThat(AssignmentLifecycle.RELEASABLE.test(new Context(true, true, false, true, false))).isFalse();
	}

}
