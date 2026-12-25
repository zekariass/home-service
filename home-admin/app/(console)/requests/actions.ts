"use server";

import { refresh } from "next/cache";
import { redirect } from "next/navigation";

import { sameOriginAction } from "@/lib/security/server-action";
import { getStaffSession } from "@/lib/session/session";
import type { RequestAbilities } from "@/features/requests/access";
import * as commands from "@/features/requests/commands";
import { refusedOutcome, type ActionOutcome } from "@/features/requests/outcome";
import { refreshesPage } from "@/features/requests/problems";

import { requestsContext, type RequestsContext } from "./_lib/context";

type Ready = Extract<RequestsContext, { kind: "ready" }>;

/**
 * Runs one of the screens' commands for the signed-in staff member (server actions are reachable
 * by a direct POST, so each checks the session and the permissions itself; the API checks them
 * again). The form names the market its page was rendered for: if the selected market changed
 * since (in another tab), nothing is sent, so an action never lands in a market the staff member
 * did not see. After a change, and after a conflict, the page is rendered again with the request's
 * latest state and lockVersion.
 */
async function run(ability: keyof RequestAbilities, formData: FormData, command: (context: Ready) => Promise<commands.CommandResult>): Promise<ActionOutcome> {
  const session = await getStaffSession();
  if (session === null) redirect("/sign-in");
  const context = await requestsContext(session);
  if (context.kind !== "ready") return refusedOutcome("unavailable");
  if (!context.abilities[ability]) return refusedOutcome("forbidden");
  if (formData.get("market") !== context.market.code) return refusedOutcome("marketChanged");
  const result = await command(context);
  if (result.outcome.status === "done" || (result.outcome.status === "failed" && refreshesPage(result.outcome.kind))) refresh();
  return result.outcome;
}

export const startReviewAction = sameOriginAction(async function startReviewAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageRequests", formData, ({ api }) => commands.startReview(api, formData));
});

export const requestClarificationAction = sameOriginAction(async function requestClarificationAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageRequests", formData, ({ api }) => commands.requestClarification(api, formData));
});

export const declineRequestAction = sameOriginAction(async function declineRequestAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageRequests", formData, ({ api }) => commands.declineRequest(api, formData));
});

export const createOfferAction = sameOriginAction(async function createOfferAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageOffers", formData, ({ api }) => commands.createOffer(api, formData));
});

export const updateOfferDraftAction = sameOriginAction(async function updateOfferDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageOffers", formData, ({ api }) => commands.updateOfferDraft(api, formData));
});

export const reviseOfferAction = sameOriginAction(async function reviseOfferAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageOffers", formData, ({ api }) => commands.reviseOffer(api, formData));
});

export const sendOfferAction = sameOriginAction(async function sendOfferAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageOffers", formData, ({ api }) => commands.sendOffer(api, formData));
});

export const withdrawOfferAction = sameOriginAction(async function withdrawOfferAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageOffers", formData, ({ api }) => commands.withdrawOffer(api, formData));
});
