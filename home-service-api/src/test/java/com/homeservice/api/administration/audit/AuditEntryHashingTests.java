package com.homeservice.api.administration.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.audit.AuditEntryHashing.HashedContent;

class AuditEntryHashingTests {

	private static final HashedContent CONTENT = new HashedContent("platform", 1, AuditEntryHashing.GENESIS_HASH,
			Instant.parse("2026-12-24T00:00:00.123456Z"), "STAFF", "staff-1", "refund.approved", "billing.refund", "r-1",
			null, "{\"amount\":12.50}", null);

	@Test
	void theHashMatchesTheDocumentedEncoding() {
		// Computed independently (Python hashlib) from the version 1 encoding:
		// home-service-audit-v1;8:platform;1:1;64:000…0;27:2026-12-24T00:00:00.123456Z;5:STAFF;7:staff-1;
		// 15:refund.approved;14:billing.refund;3:r-1;~;16:{"amount":12.50};~;
		// If this test fails, stored hashes no longer verify: never change the encoding in place.
		assertThat(AuditEntryHashing.hash(CONTENT))
			.isEqualTo("138428880f1f9bf0b63a47ac2c9012d564104ac169503184d24cc0c569e19202");
	}

	@Test
	void lengthsAreUtf8ByteCounts() {
		// Amharic "selam" is 3 UTF-16 units but 9 UTF-8 bytes, so the details field is 20 bytes
		// long, not 14. Computed independently (Python hashlib) from:
		// ...3:r-1;~;20:{"note":"ሰላም"};~;
		HashedContent amharic = new HashedContent("platform", 1, AuditEntryHashing.GENESIS_HASH,
				Instant.parse("2026-12-24T00:00:00.123456Z"), "STAFF", "staff-1", "refund.approved", "billing.refund",
				"r-1", null, "{\"note\":\"\u1230\u120b\u121d\"}", null);

		assertThat(AuditEntryHashing.hash(amharic))
			.isEqualTo("83292377620b9bd9c38c1bcf0b0fb7b8dec5a2706d081c586dcd314905b9931b");
	}

	@Test
	void everyFieldChangesTheHash() {
		String original = AuditEntryHashing.hash(CONTENT);
		HashedContent[] variants = {
				new HashedContent("other", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.refund", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 2, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.refund", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 1, "1".repeat(64), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.refund", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt().plusNanos(1000), "STAFF",
						"staff-1", "refund.approved", "billing.refund", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "SYSTEM", "staff-1",
						"refund.approved", "billing.refund", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-2",
						"refund.approved", "billing.refund", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.rejected", "billing.refund", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.invoice", "r-1", null, CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.refund", "r-2", null, CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.refund", "r-1", UUID.fromString("0193f0a0-0000-7000-8000-000000000001"),
						CONTENT.details(), null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.refund", "r-1", null, "{\"amount\":12.51}", null),
				new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF", "staff-1",
						"refund.approved", "billing.refund", "r-1", null, CONTENT.details(), "corr-1") };

		for (HashedContent variant : variants) {
			assertThat(AuditEntryHashing.hash(variant)).as(variant.toString()).isNotEqualTo(original);
		}
	}

	@Test
	void fieldBoundariesAreUnambiguous() {
		HashedContent a = new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF",
				"staff-1", "refund.approved", "billing.refund", "r-1", null, "{}", null);
		HashedContent b = new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(), "STAFF",
				"staff-1;", "refund.approved", "billing.refund", "r-1", null, "{}", null);
		HashedContent nullCorrelation = a;
		HashedContent tildeCorrelation = new HashedContent("platform", 1, CONTENT.previousHash(), CONTENT.occurredAt(),
				"STAFF", "staff-1", "refund.approved", "billing.refund", "r-1", null, "{}", "~");

		assertThat(AuditEntryHashing.hash(a)).isNotEqualTo(AuditEntryHashing.hash(b));
		assertThat(AuditEntryHashing.hash(nullCorrelation)).isNotEqualTo(AuditEntryHashing.hash(tildeCorrelation));
	}

}
