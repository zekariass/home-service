"use server";

import { refresh } from "next/cache";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";

import { isDevelopmentBuild } from "@/lib/runtime/environment";
import { sameOriginAction } from "@/lib/security/server-action";
import { getStaffSession } from "@/lib/session/session";
import type { MarketSetupAbilities } from "@/features/market-setup/access";
import { IDEMPOTENCY_KEY, MARKET_CODE } from "@/features/market-setup/api";
import * as commands from "@/features/market-setup/commands";
import { MADE_VERSIONS_COOKIE, rememberMadeVersion } from "@/features/market-setup/made-versions";
import { failedOutcome, type ActionOutcome } from "@/features/market-setup/outcome";

import { marketSetupContext, staffKey, type MarketSetupContext } from "./_lib/context";

type Ready = Extract<MarketSetupContext, { kind: "ready" }>;

const EIGHT_HOURS = 60 * 60 * 8;

/**
 * A refusal by the console itself, before anything reached the API. `unavailable` may be retried
 * unchanged, so it names the attempt's key: an attempt owed a retry stays owed.
 */
function refused(kind: "forbidden" | "unavailable", formData: FormData): ActionOutcome {
  const key = formData.get("idempotencyKey");
  const attempt = kind === "unavailable" && typeof key === "string" && IDEMPOTENCY_KEY.test(key) ? key : null;
  return { status: "failed", attempt, kind, retryable: kind === "unavailable", correlationId: null, errors: [], items: [] };
}

/**
 * Answers after which the page is rendered again, so it shows the latest state the message talks
 * about (and the next attempt carries the new lockVersion): the record changed (409
 * concurrent-change), its status no longer allows the action, the Market Pack is not complete, or
 * the go-live request went stale or was decided meanwhile.
 */
const REFRESH_AFTER = new Set(["concurrentChange", "stateConflict", "marketState", "packIncomplete", "goLiveStale", "goLiveRequestState", "goLivePending"]);

/**
 * Runs one of the screens' commands for the signed-in staff member (server actions are reachable by
 * a direct POST, so each checks the session and the permissions itself; the API checks them again,
 * and alone decides the owner-only go-live decision). The form names its market; abilities are
 * those in that market (`marketCode` null for creating a market, a permission of no market). After
 * a change the page is rendered again with the new state; a new record opens its own page.
 */
async function run(
  ability: keyof MarketSetupAbilities | null,
  formData: FormData,
  command: (context: Ready) => Promise<commands.CommandResult>,
  { perMarket = true } = {},
): Promise<ActionOutcome> {
  const session = await getStaffSession();
  if (session === null) redirect("/sign-in");
  const market = formData.get("market");
  const code = perMarket && typeof market === "string" && MARKET_CODE.test(market) ? market : null;
  if (perMarket && code === null) return refused("forbidden", formData);
  const context = await marketSetupContext(session, code);
  if (context.kind !== "ready") return refused("unavailable", formData);
  if (ability !== null && !context.abilities[ability]) return refused("forbidden", formData);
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

/** The market's time zone, in which staff type an effective time (getAdminMarket). */
async function withTimeZone(context: Ready, formData: FormData, command: (timeZone: string) => Promise<commands.CommandResult>): Promise<commands.CommandResult> {
  const code = formData.get("market") as string;
  const market = await context.api.getMarket(code);
  const key = formData.get("idempotencyKey");
  if (!market.ok) return { outcome: failedOutcome(market, typeof key === "string" && IDEMPOTENCY_KEY.test(key) ? key : null) };
  return command(market.data.timeZone);
}

export const createMarketAction = sameOriginAction(async function createMarketAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("createMarkets", formData, ({ api }) => commands.createMarket(api, formData), { perMarket: false });
});

export const saveSettingsDraftAction = sameOriginAction(async function saveSettingsDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageSetup", formData, ({ api }) => commands.saveSettingsDraft(api, formData));
});

export const publishSettingsVersionAction = sameOriginAction(async function publishSettingsVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("publishSettings", formData, (context) => withTimeZone(context, formData, (timeZone) => commands.publishSettingsVersion(context.api, formData, timeZone)));
});

export const submitSettingsVersionAction = sameOriginAction(async function submitSettingsVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("publishSettings", formData, (context) => withTimeZone(context, formData, (timeZone) => commands.submitSettingsVersion(context.api, formData, timeZone)));
});

export const decideSettingsVersionAction = sameOriginAction(async function decideSettingsVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("approveSettings", formData, ({ api }) => commands.decideSettingsVersion(api, formData));
});

export const discardSettingsDraftAction = sameOriginAction(async function discardSettingsDraftAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageSetup", formData, ({ api }) => commands.discardSettingsDraft(api, formData));
});

export const cancelSettingsVersionAction = sameOriginAction(async function cancelSettingsVersionAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("publishSettings", formData, ({ api }) => commands.cancelSettingsVersion(api, formData));
});

export const saveCityAction = sameOriginAction(async function saveCityAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageSetup", formData, ({ api }) => commands.saveCity(api, formData));
});

export const saveSubCityAction = sameOriginAction(async function saveSubCityAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageSetup", formData, ({ api }) => commands.saveSubCity(api, formData));
});

export const saveZoneAction = sameOriginAction(async function saveZoneAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("manageSetup", formData, ({ api }) => commands.saveZone(api, formData));
});

export const recordEvidenceAction = sameOriginAction(async function recordEvidenceAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("recordEvidence", formData, ({ api }) => commands.recordEvidence(api, formData));
});

export const withdrawEvidenceAction = sameOriginAction(async function withdrawEvidenceAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("recordEvidence", formData, ({ api }) => commands.withdrawEvidence(api, formData));
});

export const requestGoLiveAction = sameOriginAction(async function requestGoLiveAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("requestGoLive", formData, ({ api }) => commands.requestGoLive(api, formData));
});

export const withdrawGoLiveRequestAction = sameOriginAction(async function withdrawGoLiveRequestAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run("requestGoLive", formData, ({ api }) => commands.withdrawGoLiveRequest(api, formData));
});

/**
 * The owner's go-live decision. No permission is checked here, because there is none to check:
 * the decision belongs to the owner account alone (D16), which only the API knows. The API answers
 * anyone else with 403 go-live-owner-only, and the screen shows that.
 */
export const decideGoLiveRequestAction = sameOriginAction(async function decideGoLiveRequestAction(_previous: ActionOutcome, formData: FormData): Promise<ActionOutcome> {
  return run(null, formData, ({ api }) => commands.decideGoLiveRequest(api, formData));
});
