package com.homeservice.api.communications;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * One page of a record's timeline, newest first.
 * @param relatedRecordsTruncated the record has more related records than
 * {@link ContactLogLimits#TIMELINE_MAX_RELATED_RECORDS}: the oldest are left out
 */
public record TimelinePage(RecordRef record, List<TimelineItemView> items, boolean relatedRecordsTruncated,
		@Nullable PagePosition next) {

}
