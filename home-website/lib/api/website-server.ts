import "server-only";

import { headers } from "next/headers";

import { clientIpFrom, serviceKey } from "./service-key";

/*
 * When the payment and sign-in calls carry the website server's credential (lib/api/service-key.ts explains the
 * two variables): read on the server for each call, never at build time, never logged.
 */

/** What to send as X-Service-Key and X-Client-IP on this request, or undefined to send neither. */
export async function websiteServerCredential(): Promise<{ readonly serviceKey: string; readonly clientIp: string | null } | undefined> {
  const key = serviceKey();
  if (key === null) return undefined;
  return { serviceKey: key, clientIp: clientIpFrom(await headers()) };
}
