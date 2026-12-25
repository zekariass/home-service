/*
 * Path pieces the customer operations share: record IDs (UUIDs) and the cursor of a paged list.
 * Each is checked before it goes into a URL, so a value from a form or a link can never change the
 * path or add a query parameter.
 */

export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** booking.yaml Cursor: at most 200 characters. The API's cursors are opaque; anything else is dropped. */
const CURSOR = /^[A-Za-z0-9._~=-]{1,200}$/;

export function isUuid(value: unknown): value is string {
  return typeof value === "string" && UUID.test(value);
}

/** `/prefix/<id>/suffix`, or throws for a value that is not a UUID. */
export function idPath(prefix: string, id: string, suffix = ""): string {
  if (!UUID.test(id)) throw new Error("Not an ID");
  return `${prefix}/${encodeURIComponent(id)}${suffix}`;
}

/** A cursor from a query string, or null when there is none or it is not one the API gives. */
export function cursorOf(value: unknown): string | null {
  return typeof value === "string" && CURSOR.test(value) ? value : null;
}

/** A query string from the parameters that are set, encoded; "" when none is. */
export function queryOf(parameters: Record<string, string | readonly string[] | null | undefined>): string {
  const search = new URLSearchParams();
  for (const [name, value] of Object.entries(parameters)) {
    if (value === null || value === undefined) continue;
    for (const item of typeof value === "string" ? [value] : value) search.append(name, item);
  }
  const query = search.toString();
  return query === "" ? "" : `?${query}`;
}
