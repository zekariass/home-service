package com.homeservice.api.administration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.AuditChainVerification.Kind;
import com.homeservice.api.administration.AuditChainVerification.Problem;

class AuditChainVerificationTests {

	private static final String HASH = "a".repeat(64);

	@Test
	void anIntactChainGivesItsHeadAsTheAnchor() {
		AuditChainVerification verification = new AuditChainVerification("platform", 5, HASH, null);

		assertThat(verification.valid()).isTrue();
		assertThat(verification.anchor()).isEqualTo(new AuditChainAnchor(5, HASH));
	}

	@Test
	void anEmptyChainIsValidButHasNoAnchor() {
		AuditChainVerification verification = new AuditChainVerification("platform", 0, null, null);

		assertThat(verification.valid()).isTrue();
		assertThat(verification.anchor()).isNull();
	}

	@Test
	void aBrokenChainHasNoAnchor() {
		AuditChainVerification verification = new AuditChainVerification("platform", 3, HASH,
				new Problem(3, Kind.CONTENT_MODIFIED, "Entry 3 was modified"));

		assertThat(verification.valid()).isFalse();
		assertThat(verification.anchor()).isNull();
	}

	@Test
	void anchorsAreChecked() {
		assertThatIllegalArgumentException().isThrownBy(() -> new AuditChainAnchor(0, HASH));
		assertThatIllegalArgumentException().isThrownBy(() -> new AuditChainAnchor(1, "A".repeat(64)));
		assertThatIllegalArgumentException().isThrownBy(() -> new AuditChainAnchor(1, "a".repeat(63)));
	}

}
