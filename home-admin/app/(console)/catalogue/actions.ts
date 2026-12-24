"use server";

import { refresh } from "next/cache";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";

import { isDevelopmentBuild } from "@/lib/runtime/environment";
import { getStaffSession } from "@/lib/session/session";
import type { CatalogueAbilities } from "@/features/catalogue/access";
import * as commands from "@/features/catalogue/commands";
import { MADE_VERSIONS_COOKIE, rememberMadeVersion } from "@/features/catalogue/made-versions";
import type { ActionOutcome } from "@/features/catalogue/outcome";

import { catalogueContext, staffKey, type CatalogueContext } from "./_lib/context";

type Ready = Extract<CatalogueContext, { kind: "ready" }>;

const EIGHT_HOURS = 60 * 60 * 8;

function refused(kind: "forbidden" | "unavailable"): ActionOutcome {
  return { status: "failed", attempt: null, kind, retryable: kind === "unavailable", correlationId: null, errors: [], testRun: null };
}

/**
 * Runs one of the screen's commands for the signed-in staff member (server actions are reachable by
 * a direct POST, so each checks the session and the permissions itself; the API checks them again).
 * After a change the page is rendered again with the new state (and the new lockVersion); a new
 * draft opens its own page.
 */
async function run(ability: keyof CatalogueAbilities, command: (context: Ready) => Promise<commands.CommandResult>): Promise<ActionOutcome> {
  const session = await getStaffSession();
  if (session === null) redirect("/sign-in");
  const context = await catalogueContext(session);
  if (context.kind !== "ready") return refused("unavailable");
  if (!context.abilities[ability]) return refused("forbidden");
  const result = await command(context);
  if (result.madeVersionId !== undefined) {
    const jar = await cookies();
    jar.set(MADE_VERSIONS_COOKIE, rememberMadeVersion(jar.get(MADE_VERSIONS_COOKIE)?.value, staffKey(session), result.madeVersionId), {
      httpOnly: true,
      sameSite: "lax",
      path: "/",
      secure: !isDevelopmentBuild(),
      maxAge: EIGHT_HOURS,
    });
  }
  if (result.outcome.status === "done") {
    if (result.redirectTo !== undefined) redirect(result.redirectTo);
    refresh();
  }
  return result.outcome;
}

export async function savePriceBookDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", ({ api }) => commands.savePriceBookDraft(api, formData));
}

export async function submitPriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", ({ api, market }) => commands.submitPriceBookVersion(api, formData, market.timeZone));
}

export async function withdrawPriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", ({ api }) => commands.withdrawPriceBookVersion(api, formData));
}

export async function discardPriceBookDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", ({ api }) => commands.discardPriceBookDraft(api, formData));
}

export async function cancelPriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", ({ api }) => commands.cancelPriceBookVersion(api, formData));
}

export async function decidePriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("approvePriceBooks", ({ api }) => commands.decidePriceBookVersion(api, formData));
}

export async function saveFormDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageForms", ({ api }) => commands.saveFormDraft(api, formData));
}

export async function publishFormVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("publishForms", ({ api, market }) => commands.publishFormVersion(api, formData, market.timeZone));
}

export async function discardFormDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageForms", ({ api }) => commands.discardFormDraft(api, formData));
}
