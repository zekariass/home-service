package com.homeservice.api.communications;

/**
 * What a timeline item is about, from the record it belongs to (communications.yaml
 * TimelineItemKind): STATUS the timeline's own record; the others a related record's status, a
 * contact, or OTHER for any other related record.
 */
public enum TimelineItemKind {

	STATUS, OFFER, ASSIGNMENT, VISIT, CHANGE_REQUEST, INVOICE, PAYMENT, CASE, FOLLOW_UP_TASK, CONTACT, OTHER

}
