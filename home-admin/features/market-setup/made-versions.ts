/*
 * The settings versions a staff member made through this console: created, edited or sent for
 * approval. The contract names the creator and the submitter of a version, not its editors, and the
 * development sign-in placeholder has no staff ID (D5), so to hide the approve and reject buttons
 * from a version's creator and editors the console remembers its own makers' actions, in an
 * httpOnly cookie that the screen's server actions write. It is a convenience only: the API
 * decides (403 for any maker), and the screen shows that refusal too.
 * Follow-up (P1.Y2): the contract could give each settings version its makers, or say whether the caller
 * may decide it; then this cookie goes.
 */

export const MADE_VERSIONS_COOKIE = "hs-admin-made-market-settings";

/** Remembered versions per staff member, most recent first; older ones drop off. */
const MAX_VERSIONS = 40;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

interface Stored {
  /** Who made them: the session's display name with the placeholder; the staff ID once P0.12 lands. */
  readonly by: string;
  readonly ids: readonly string[];
}

function decode(value: string | undefined): Stored | null {
  if (value === undefined) return null;
  try {
    const parsed = JSON.parse(value) as { by?: unknown; ids?: unknown };
    if (typeof parsed.by !== "string" || !Array.isArray(parsed.ids)) return null;
    return { by: parsed.by, ids: parsed.ids.filter((id): id is string => typeof id === "string" && UUID.test(id)).slice(0, MAX_VERSIONS) };
  } catch {
    return null;
  }
}

/** The version IDs the cookie names for this staff member (none if it belongs to someone else). */
export function madeVersionIds(cookieValue: string | undefined, staffKey: string): readonly string[] {
  const stored = decode(cookieValue);
  return stored !== null && stored.by === staffKey ? stored.ids : [];
}

/** The cookie's new value once this staff member made the version (another member's list is replaced). */
export function rememberMadeVersion(cookieValue: string | undefined, staffKey: string, versionId: string): string {
  if (!UUID.test(versionId)) return cookieValue ?? JSON.stringify({ by: staffKey, ids: [] });
  const ids = madeVersionIds(cookieValue, staffKey).filter((id) => id !== versionId);
  return JSON.stringify({ by: staffKey, ids: [versionId, ...ids].slice(0, MAX_VERSIONS) });
}
