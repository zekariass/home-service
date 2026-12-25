"use server";

import { refresh } from "next/cache";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";

import { isDevelopmentBuild } from "@/lib/runtime/environment";
import { sameOriginAction } from "@/lib/security/server-action";
import { getStaffSession } from "@/lib/session/session";
import type { CatalogueAbilities } from "@/features/catalogue/access";
import { IDEMPOTENCY_KEY } from "@/features/catalogue/api";
import * as commands from "@/features/catalogue/commands";
import { MADE_VERSIONS_COOKIE, rememberMadeVersion } from "@/features/catalogue/made-versions";
import type { ActionOutcome } from "@/features/catalogue/outcome";

import { catalogueContext, staffKey, type CatalogueContext } from "./_lib/context";

type Ready = Extract<CatalogueContext, { kind: "ready" }>;

const EIGHT_HOURS = 60 * 60 * 8;

/**
 * A refusal by the console itself, before anything reached the API. `unavailable` (the market
 * context could not be loaded) may be retried unchanged, so it names the attempt's key: an attempt
 * that was owed a retry (outcome.ts `retryOwed`) stays owed, and the next try repeats it exactly.
 */
function refused(kind: "forbidden" | "unavailable" | "marketChanged", formData: FormData): ActionOutcome {
  const key = formData.get("idempotencyKey");
  const attempt = kind === "unavailable" && typeof key === "string" && IDEMPOTENCY_KEY.test(key) ? key : null;
  return { status: "failed", attempt, kind, retryable: kind === "unavailable", correlationId: null, errors: [], testRun: null };
}

/**
 * Answers after which the page is rendered again: the version changed under the staff member (409
 * concurrent-change, config-version-state-conflict), so the page shows its latest state, as the
 * message says, and the next attempt carries its new lockVersion.
 */
const REFRESH_AFTER = new Set(["concurrentChange", "stateConflict"]);

/**
 * Runs one of the screen's commands for the signed-in staff member (server actions are reachable by
 * a direct POST, so each checks the session and the permissions itself; the API checks them again).
 * The form names the market its page was rendered for: if the selected market changed since (in
 * another tab), nothing is sent, so an action never lands in a market the staff member did not
 * see. After a change the page is rendered again with the new state (and the new lockVersion); a
 * new draft opens its own page.
 */
async function run(ability: keyof CatalogueAbilities, formData: FormData, command: (context: Ready) => Promise<commands.CommandResult>): Promise<ActionOutcome> {
  const session = await getStaffSession();
  if (session === null) redirect("/sign-in");
  const context = await catalogueContext(session);
  if (context.kind !== "ready") return refused("unavailable", formData);
  if (!context.abilities[ability]) return refused("forbidden", formData);
  if (formData.get("market") !== context.market.code) return refused("marketChanged", formData);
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
  } else if (result.outcome.status === "failed" && REFRESH_AFTER.has(result.outcome.kind)) {
    refresh();
  }
  return result.outcome;
}

export const savePriceBookDraftAction = sameOriginAction(async function savePriceBookDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", formData, ({ api }) => commands.savePriceBookDraft(api, formData));
});

export const submitPriceBookVersionAction = sameOriginAction(async function submitPriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", formData, ({ api, market }) => commands.submitPriceBookVersion(api, formData, market.timeZone));
});

export const withdrawPriceBookVersionAction = sameOriginAction(async function withdrawPriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", formData, ({ api }) => commands.withdrawPriceBookVersion(api, formData));
});

export const discardPriceBookDraftAction = sameOriginAction(async function discardPriceBookDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", formData, ({ api }) => commands.discardPriceBookDraft(api, formData));
});

export const cancelPriceBookVersionAction = sameOriginAction(async function cancelPriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("managePriceBooks", formData, ({ api }) => commands.cancelPriceBookVersion(api, formData));
});

export const decidePriceBookVersionAction = sameOriginAction(async function decidePriceBookVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("approvePriceBooks", formData, ({ api }) => commands.decidePriceBookVersion(api, formData));
});

export const saveFormDraftAction = sameOriginAction(async function saveFormDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageForms", formData, ({ api }) => commands.saveFormDraft(api, formData));
});

export const publishFormVersionAction = sameOriginAction(async function publishFormVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("publishForms", formData, ({ api, market }) => commands.publishFormVersion(api, formData, market.timeZone));
});

export const discardFormDraftAction = sameOriginAction(async function discardFormDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageForms", formData, ({ api }) => commands.discardFormDraft(api, formData));
});
