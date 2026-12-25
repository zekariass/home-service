import type { CustomerSession } from "@/lib/session/cookies";

/* Obviously fake values only (AGENTS.md: no personal data in fixtures). */

export const NOW = Date.parse("2027-01-05T07:00:00Z");

export const session: CustomerSession = {
  sessionId: "01941f6c-8a00-7b2c-8d3e-1a2b3c4d5e6f",
  accountId: "01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f",
  market: "ET",
  deviceId: "3f0c9d2e-0000-4000-8000-000000000001",
  refreshToken: "hsrt_example-opaque-refresh-token",
  refreshTokenExpiresAt: NOW + 30 * 24 * 3600 * 1000,
  accessToken: "eyJ.example-access-token.signature",
  accessTokenExpiresAt: NOW + 10 * 60 * 1000,
};

export const tokens = {
  tokenType: "Bearer" as const,
  accessToken: "eyJ.example-new-access-token.signature",
  expiresIn: 600,
  refreshToken: "hsrt_example-rotated-refresh-token",
  refreshTokenExpiresAt: "2027-02-04T07:00:00Z",
  sessionId: session.sessionId,
  accountId: session.accountId,
  accountType: "CUSTOMER" as const,
};

/** A fetch that answers from a list of responses and records the requests. */
export function fakeFetch(...responses: Array<() => Response>) {
  const calls: Request[] = [];
  const fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
    calls.push(new Request(input, init));
    const next = responses.shift();
    if (next === undefined) throw new Error("No more responses");
    return next();
  };
  return { fetch: fetch as typeof globalThis.fetch, calls };
}

export function json(status: number, body: unknown, headers: Record<string, string> = {}): () => Response {
  return () =>
    new Response(JSON.stringify(body), {
      status,
      headers: { "content-type": status >= 400 ? "application/problem+json" : "application/json", "x-correlation-id": "0b7c2d3e-example-correlation", ...headers },
    });
}

/** A fetch failure before anything was sent: the API refused the connection. */
export function connectionRefused(): () => Response {
  return () => {
    throw Object.assign(new TypeError("fetch failed"), { cause: Object.assign(new Error("connect ECONNREFUSED"), { code: "ECONNREFUSED" }) });
  };
}

/** A fetch failure after the request was sent: the connection was reset before the answer. */
export function connectionReset(): () => Response {
  return () => {
    throw Object.assign(new TypeError("fetch failed"), { cause: Object.assign(new Error("other side closed"), { code: "UND_ERR_SOCKET" }) });
  };
}
