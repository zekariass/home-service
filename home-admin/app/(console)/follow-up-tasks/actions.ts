"use server";

import { refresh } from "next/cache";
import { redirect } from "next/navigation";

import { sameOriginAction } from "@/lib/security/server-action";
import { getStaffSession } from "@/lib/session/session";
import type { ContactAbilities } from "@/features/contacts/access";
import * as commands from "@/features/contacts/commands";
import { refreshesPage, refusedOutcome, type ActionOutcome } from "@/features/contacts/outcome";

import { contactsContext, type ContactsContext } from "@/features/contacts/context";

type Ready = Extract<ContactsContext, { kind: "ready" }>;

/**
 * Runs one of the contact panel's or the task page's commands for the signed-in staff member
 * (server actions are reachable by a direct POST, so each checks the session and the permissions
 * itself; the API checks them again). The form names the market its page was rendered for: if the
 * selected market changed since, nothing is sent. After a change, and after a task conflict, the
 * page is rendered again. Nothing here logs a form's values.
 */
async function run(ability: keyof ContactAbilities, formData: FormData, command: (context: Ready) => Promise<ActionOutcome>): Promise<ActionOutcome> {
  const session = await getStaffSession();
  if (session === null) redirect("/sign-in");
  const context = await contactsContext(session);
  if (context.kind !== "ready") return refusedOutcome("unavailable");
  if (!context.abilities[ability]) return refusedOutcome("forbidden");
  if (formData.get("market") !== context.market.code) return refusedOutcome("marketChanged");
  const outcome = await command(context);
  if (outcome.status === "done" || (outcome.status === "failed" && refreshesPage(outcome.kind))) refresh();
  return outcome;
}

export const logContactAction = sameOriginAction(async function logContactAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("recordContacts", formData, ({ api, market }) => commands.logContact(api, formData, { now: Date.now(), timeZone: market.timeZone }));
});

export const completeTaskAction = sameOriginAction(async function completeTaskAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("recordContacts", formData, ({ api }) => commands.completeTask(api, formData));
});

export const reassignTaskAction = sameOriginAction(async function reassignTaskAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("recordContacts", formData, ({ api }) => commands.reassignTask(api, formData));
});
