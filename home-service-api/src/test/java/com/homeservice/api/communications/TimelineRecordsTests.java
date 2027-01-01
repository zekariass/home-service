package com.homeservice.api.communications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.id.UuidV7;

/**
 * Asking every {@link TimelineSource} as one: fail closed without a source, the related records merged
 * newest first, and the {@code timelineMaxRelatedRecords} cap (communications.yaml BOUND).
 */
class TimelineRecordsTests {

	static final UUID STAFF = UUID.fromString("0195c0de-0000-7000-8000-00000000a001");

	static final RecordRef OCCURRENCE = RecordRef.of("scheduling.occurrence", UuidV7.next());

	@Test
	void aRecordNoSourceOwnsIsNeverVisible() {
		TimelineRecords records = new TimelineRecords(List.of(new FixedSource(false, List.of())));

		assertThat(records.canView(RecordRef.of("customer.customer", UuidV7.next()), STAFF)).isFalse();
		assertThatThrownBy(() -> records.requireVisible(OCCURRENCE, STAFF)).isInstanceOf(RecordNotFoundException.class);
		assertThat(new TimelineRecords(List.of()).canView(OCCURRENCE, STAFF)).isFalse();
	}

	@Test
	void aRecordIsVisibleWhenItsOwningSourceSaysSo() {
		TimelineRecords records = new TimelineRecords(
				List.of(new FixedSource(false, List.of()), new FixedSource(true, List.of())));

		assertThat(records.canView(OCCURRENCE, STAFF)).isTrue();
	}

	@Test
	void relatedRecordsAreMergedNewestFirstWithoutTheRecordItself() {
		RecordRef older = RecordRef.of("assignment.assignment", UuidV7.next());
		RecordRef newer = RecordRef.of("scheduling.change-request", UuidV7.next());
		TimelineRecords records = new TimelineRecords(List.of(new FixedSource(false, List.of(older, OCCURRENCE)),
				new FixedSource(false, List.of(newer, older))));

		TimelineRecords.Related related = records.related(OCCURRENCE);

		assertThat(related.records()).containsExactly(newer, older);
		assertThat(related.truncated()).isFalse();
	}

	@Test
	void atMostTheCapIsReadAndTheOldestAreLeftOut() {
		int max = ContactLogLimits.TIMELINE_MAX_RELATED_RECORDS;
		List<RecordRef> many = IntStream.range(0, max + 50)
			.mapToObj(i -> RecordRef.of("assignment.assignment", UuidV7.next()))
			.toList();
		FixedSource source = new FixedSource(false, many);
		TimelineRecords records = new TimelineRecords(List.of(source));

		TimelineRecords.Related related = records.related(OCCURRENCE);

		assertThat(source.limits).containsExactly(max + 1);
		assertThat(related.records()).hasSize(max).containsExactlyElementsOf(many.reversed().subList(0, max));
		assertThat(related.truncated()).isTrue();
		assertThat(records.related(RecordRef.of("scheduling.agreement", UuidV7.next())).truncated()).isTrue();
		assertThat(new TimelineRecords(List.of(new FixedSource(false, many.subList(0, max)))).related(OCCURRENCE)
			.truncated()).isFalse();
	}

	@Test
	void onlyVisibleRelatedRecordsAreKept() {
		RecordRef hidden = RecordRef.of("billing.invoice", UuidV7.next());
		RecordRef shown = RecordRef.of("assignment.assignment", UuidV7.next());
		TimelineSource source = new TimelineSource() {

			@Override
			public boolean canView(RecordRef record, UUID staffUserId) {
				return !record.equals(hidden);
			}

			@Override
			public List<RecordRef> relatedRecords(RecordRef record, int limit) {
				return List.of(hidden, shown);
			}

		};

		assertThat(new TimelineRecords(List.of(source)).visibleRelated(OCCURRENCE, STAFF).records())
			.containsExactly(shown);
	}

	@Test
	void visibilityIsAskedOncePerTypeForTheNamedStaffUser() {
		UUID owner = UuidV7.next();
		List<RecordRef> invoices = IntStream.range(0, 5).mapToObj(i -> RecordRef.of("billing.invoice", UuidV7.next())).toList();
		RecordRef assignment = RecordRef.of("assignment.assignment", UuidV7.next());
		List<RecordRef> all = new ArrayList<>(invoices);
		all.add(assignment);
		List<RecordRef> asked = new ArrayList<>();
		List<UUID> askedFor = new ArrayList<>();
		TimelineSource source = new TimelineSource() {

			@Override
			public boolean canView(RecordRef record, UUID staffUserId) {
				asked.add(record);
				askedFor.add(staffUserId);
				return record.recordType().equals("billing.invoice");
			}

			@Override
			public List<RecordRef> relatedRecords(RecordRef record, int limit) {
				return all;
			}

		};

		List<RecordRef> visible = new TimelineRecords(List.of(source)).visibleRelated(OCCURRENCE, owner).records();

		assertThat(visible).containsExactlyElementsOf(invoices.reversed());
		assertThat(asked).hasSize(2).extracting(RecordRef::recordType)
			.containsExactlyInAnyOrder("billing.invoice", "assignment.assignment");
		assertThat(askedFor).containsOnly(owner);
	}

	/** A source with a fixed answer, which returns at most the limit it is asked for, as sources must. */
	static final class FixedSource implements TimelineSource {

		final boolean visible;

		final List<RecordRef> related;

		final List<Integer> limits = new ArrayList<>();

		FixedSource(boolean visible, List<RecordRef> related) {
			this.visible = visible;
			this.related = related;
		}

		@Override
		public boolean canView(RecordRef record, UUID staffUserId) {
			return this.visible;
		}

		@Override
		public List<RecordRef> relatedRecords(RecordRef record, int limit) {
			this.limits.add(limit);
			return this.related.reversed().stream().limit(limit).toList();
		}

	}

}
