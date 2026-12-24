package com.homeservice.api.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class OwnerOnlyFileAccessPolicyTests {

	static final UUID MARKET = UUID.fromString("00000000-0000-7000-8000-000000000001");

	static final OwnerReference OWNER = new OwnerReference("provider", UUID.randomUUID());

	final FileAccessPolicy policy = new OwnerOnlyFileAccessPolicy();

	@Test
	void allowsTheOwnerANormalFile() {
		assertThat(this.policy.mayIssueDownloadUrl(file(FileClassification.NORMAL),
				new FileAccessRequest(MARKET, OWNER)))
			.isTrue();
	}

	@Test
	void deniesSomeoneElseANormalFile() {
		assertThat(this.policy.mayIssueDownloadUrl(file(FileClassification.NORMAL),
				new FileAccessRequest(MARKET, new OwnerReference("provider", UUID.randomUUID()))))
			.isFalse();
		assertThat(this.policy.mayIssueDownloadUrl(file(FileClassification.NORMAL),
				new FileAccessRequest(MARKET, new OwnerReference("customer", OWNER.id()))))
			.isFalse();
	}

	@Test
	void deniesTheOwnerInAnotherMarket() {
		assertThat(this.policy.mayIssueDownloadUrl(file(FileClassification.NORMAL),
				new FileAccessRequest(UUID.randomUUID(), OWNER)))
			.isFalse();
	}

	@ParameterizedTest
	@EnumSource(value = FileClassification.class, names = { "SENSITIVE", "CHILD_OR_ELDERLY" })
	void deniesEvenTheOwnerAProtectedFile(FileClassification classification) {
		assertThat(this.policy.mayIssueDownloadUrl(file(classification), new FileAccessRequest(MARKET, OWNER)))
			.isFalse();
	}

	private static StoredFile file(FileClassification classification) {
		Instant now = Instant.parse("2026-12-24T00:00:00Z");
		return new StoredFile(UUID.randomUUID(), MARKET, OWNER, FilePurpose.COMPLETION_PHOTO, classification,
				FileStatus.AVAILABLE, FileContentType.JPEG, 10L, "0".repeat(64), now, now.plusSeconds(60), null);
	}

}
