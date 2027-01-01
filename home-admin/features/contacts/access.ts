/**
 * The permission codes communications.yaml names for the contact log, follow-up tasks and
 * timelines. OPEN-QUESTION (P1.G0-C, Q1, contracts/openapi/modules/communications.yaml): which
 * roles hold them is open; the console invents none. Recording never implies viewing, so each
 * ability checks every code it needs. These only shape the page: the API enforces them (403), and
 * also the record's own view rule (404).
 */
export const PERMISSIONS = {
  viewContacts: "communications.view-contacts",
  recordContacts: "communications.record-contacts",
  viewTimelines: "communications.view-timelines",
} as const;

export function contactAbilities(permissions: readonly string[]) {
  const viewContacts = permissions.includes(PERMISSIONS.viewContacts);
  return {
    /** The contact list and follow-up tasks, with their free text. */
    viewContacts,
    /** Log a contact; complete and reassign tasks (communications.yaml: with view-contacts). */
    recordContacts: viewContacts && permissions.includes(PERMISSIONS.recordContacts),
    /** The record's timeline; its CONTACT and FOLLOW_UP_TASK items also need view-contacts (the API leaves them out). */
    viewTimelines: permissions.includes(PERMISSIONS.viewTimelines),
  };
}

export type ContactAbilities = ReturnType<typeof contactAbilities>;
