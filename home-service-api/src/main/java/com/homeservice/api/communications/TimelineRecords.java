package com.homeservice.api.communications;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Every module's {@link TimelineSource}, asked as one (communications.yaml MODULE, THE TIMELINE). A
 * record is visible when a source says so; with no source for its type it never is (fail closed). A
 * record's related records are merged from every source, newest first (UUIDv7 IDs, descending), and
 * capped at {@link ContactLogLimits#TIMELINE_MAX_RELATED_RECORDS}.
 */
@Component
class TimelineRecords {

	/** UUIDv7 order: the canonical text compares as the unsigned 128-bit value. */
	static final Comparator<RecordRef> NEWEST_FIRST = Comparator
		.comparing((RecordRef ref) -> ref.recordId().toString())
		.reversed();

	private final List<TimelineSource> sources;

	TimelineRecords(List<TimelineSource> sources) {
		this.sources = List.copyOf(sources);
	}

	/** The related records of a record, and whether some were left out. */
	record Related(List<RecordRef> records, boolean truncated) {

	}

	boolean canView(RecordRef record, UUID staffUserId) {
		for (TimelineSource source : this.sources) {
			if (source.canView(record, staffUserId)) {
				return true;
			}
		}
		return false;
	}

	/** @throws RecordNotFoundException unless a source says the caller may see the record */
	void requireVisible(RecordRef record, UUID staffUserId) {
		if (!canView(record, staffUserId)) {
			throw new RecordNotFoundException();
		}
	}

	/** The newest related records of every source, at most the cap, whether or not the caller may see them. */
	Related related(RecordRef record) {
		int max = ContactLogLimits.TIMELINE_MAX_RELATED_RECORDS;
		Set<RecordRef> merged = new LinkedHashSet<>();
		for (TimelineSource source : this.sources) {
			for (RecordRef related : source.relatedRecords(record, max + 1)) {
				if (!related.equals(record)) {
					merged.add(related);
				}
			}
		}
		List<RecordRef> newest = new ArrayList<>(merged);
		newest.sort(NEWEST_FIRST);
		boolean truncated = newest.size() > max;
		return new Related(truncated ? List.copyOf(newest.subList(0, max)) : List.copyOf(newest), truncated);
	}

	/**
	 * {@link #related}, keeping only the records the caller may see. Related records come from the
	 * sources' market-scoped queries, so they exist in the market: whether the caller may see them
	 * depends on their type only, and is asked once per type, with the newest record of that type.
	 */
	Related visibleRelated(RecordRef record, UUID staffUserId) {
		Related related = related(record);
		Map<String, Boolean> visibleTypes = new HashMap<>();
		return new Related(related.records()
			.stream()
			.filter(ref -> visibleTypes.computeIfAbsent(ref.recordType(), type -> canView(ref, staffUserId)))
			.toList(), related.truncated());
	}

}
