package com.homeservice.api.communications;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * Timeline items carry codes only (communications.yaml REASONS ARE NOT ALWAYS CODES): a status history
 * reason is shown only when it is a code of at most 64 characters, and any other reason is left out
 * with {@code reasonGiven}.
 */
class RecordTimelineServiceTests {

	static final String STAFF_ID = "0195c0de-0000-7000-8000-00000000a001";

	@ParameterizedTest
	@ValueSource(strings = { "customer-provided", "staff-note:0195c0de-0000-7000-8000-00000000a001", "expired",
			"no-show:provider", "d15-claim", "retry-123" })
	void aReasonCodeIsShown(String reason) {
		TimelineItemView item = RecordTimelineService.statusItem(entry(reason), TimelineItemKind.STATUS);

		assertThat(item.reasonCode()).isEqualTo(reason);
		assertThat(item.reasonGiven()).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Test setup", "Suspended after a complaint by the customer", "expired.", "Expired",
			"a--b c", "0911234567", "251911234567", "call:0911234567", "call-091-123-4567", "callback:0911-234-567",
			"staff-note:0195c0de-0000-7000-8000-00000000a001:0911234567" })
	void freeTextIsNeverShown(String reason) {
		TimelineItemView item = RecordTimelineService.statusItem(entry(reason), TimelineItemKind.ASSIGNMENT);

		assertThat(item.reasonCode()).isNull();
		assertThat(item.reasonGiven()).isTrue();
	}

	@Test
	void aCodeLongerThan64CharactersIsNotShown() {
		String tooLong = "a".repeat(65);

		assertThat(RecordTimelineService.statusItem(entry(tooLong), TimelineItemKind.STATUS).reasonCode()).isNull();
		assertThat(RecordTimelineService.statusItem(entry("a".repeat(64)), TimelineItemKind.STATUS).reasonCode())
			.isEqualTo("a".repeat(64));
	}

	@Test
	void anEntryWithoutAReasonSaysNothingAboutOne() {
		TimelineItemView item = RecordTimelineService.statusItem(entry(null), TimelineItemKind.STATUS);

		assertThat(item.reasonCode()).isNull();
		assertThat(item.reasonGiven()).isFalse();
		assertThat(item.actorType()).isEqualTo(ActorType.STAFF);
		assertThat(item.staffUserId()).isEqualTo(UUID.fromString(STAFF_ID));
		assertThat(item.event()).isEqualTo("CONFIRM");
		assertThat(item.fromStatus()).isEqualTo("SCHEDULED");
		assertThat(item.toStatus()).isEqualTo("PROVIDER_CONFIRMED");
	}

	private static StatusHistoryEntry entry(@Nullable String reason) {
		UUID record = UuidV7.next();
		return new StatusHistoryEntry(UuidV7.next(), "scheduling.occurrence", record, UuidV7.next(), 2, "SCHEDULED",
				"PROVIDER_CONFIRMED", "CONFIRM", Actor.staff(STAFF_ID), "admin-console", reason, null,
				Instant.parse("2027-01-12T07:05:00Z"), Instant.parse("2027-01-12T07:05:01Z"));
	}

}
