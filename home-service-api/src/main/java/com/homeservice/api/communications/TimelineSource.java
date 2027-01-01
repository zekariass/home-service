package com.homeservice.api.communications;

import java.util.List;
import java.util.UUID;

/**
 * SPI: the records a module owns, for the contact log, follow-up tasks and timelines
 * (communications.yaml MODULE and THE TIMELINE). Each module that owns a record type implements it
 * as a bean, in its own module, calling only its own records; communications never calls those
 * modules otherwise and never listens to their events, so there is no cycle.
 * <p>
 * FAIL CLOSED: a record that no source says the caller may see is answered with 404, so a record
 * type without a source (for example {@code customer.customer} today) has no contacts, tasks or
 * timeline.
 * <p>
 * Both methods run in the caller's market scope ({@code MarketScope.require()}), inside a read-only
 * transaction, and read stored data only.
 */
public interface TimelineSource {

	/**
	 * Whether the staff user may see the record: it exists in the current market, and the user, an
	 * active staff user, holds the owning module's view permission for it there. False for a record type
	 * this source does not own. The user is named, not taken from the sign-in: it is the caller for a
	 * request, and the new owner when a follow-up task is given to someone (identity's
	 * {@code MarketPermissions.staffUserHas}).
	 * @param staffUserId the staff user whose permissions are checked in the current market
	 */
	boolean canView(RecordRef record, UUID staffUserId);

	/**
	 * The records related to {@code record} whose status changes belong on its timeline, as this module
	 * knows them (for example an invoice's payments, an occurrence's assignments), for a record of any
	 * type; empty when there are none. Newest first (UUIDv7 IDs, descending), at most {@code limit}.
	 * Their visibility is checked separately with {@link #canView}.
	 */
	List<RecordRef> relatedRecords(RecordRef record, int limit);

}
