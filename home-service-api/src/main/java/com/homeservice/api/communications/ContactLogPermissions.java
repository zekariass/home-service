package com.homeservice.api.communications;

import com.homeservice.api.identity.Permission;

/**
 * The staff permissions of the contact log, follow-up tasks and timelines (communications.yaml
 * PERMISSIONS). Every operation also needs the record's own view rule, which its module's
 * {@link TimelineSource} checks.
 * OPEN-QUESTION (P1.G0-C, Q1; https://github.com/zekariass/home-service/pull/129): which roles hold
 * these. Placeholder: no migration grants them; nobody holds them until identity's roles are seeded.
 */
public final class ContactLogPermissions {

	/** Contacts with their summaries, and follow-up tasks. */
	public static final Permission VIEW_CONTACTS = Permission.of("communications.view-contacts");

	/** Log a contact; create, complete and reassign follow-up tasks (with {@link #VIEW_CONTACTS}). */
	public static final Permission RECORD_CONTACTS = Permission.of("communications.record-contacts");

	/** A record's timeline; its CONTACT and FOLLOW_UP_TASK items also need {@link #VIEW_CONTACTS}. */
	public static final Permission VIEW_TIMELINES = Permission.of("communications.view-timelines");

	private ContactLogPermissions() {
	}

}
