import type { Schema } from "@home-service/api-client";

import { callApi, type ApiConnection, type ApiResult } from "./http";

/*
 * Identity's session operations (contracts/openapi/modules/identity.yaml), implemented by the API
 * (P0.12): refresh names the market with X-Market; sign-out sends the access token and the
 * account's own market. The code operations (sign-in, resend and step-up), which identity limits
 * per client, are in the server-only lib/api/sign-in.ts with the website server's credential.
 *
 * No `import "server-only"`: proxy.ts refreshes tokens with this module.
 */

export type OtpChallenge = Schema<"OtpChallenge">;
export type SessionTokens = Schema<"SessionTokens">;
export type AccessToken = Schema<"AccessToken">;

export function refreshTokens(connection: ApiConnection, market: string, body: Schema<"RefreshRequest">): Promise<ApiResult<SessionTokens>> {
  return callApi(connection, { operation: "refreshTokens", method: "POST", path: "/api/v1/auth/tokens/refresh", market, body });
}

export function signOut(connection: ApiConnection, market: string, accessToken: string): Promise<ApiResult<unknown>> {
  return callApi(connection, { operation: "signOut", method: "DELETE", path: "/api/v1/auth/sessions/current", market, accessToken });
}
