import type { Schema } from "@home-service/api-client";

import { callApi, type ApiConnection, type ApiResult } from "./http";

/*
 * Identity's customer operations (contracts/openapi/modules/identity.yaml), implemented by the API
 * (P0.12). Sign-in, verification and refresh name the market with X-Market; signed-in calls send the
 * access token and the account's own market.
 *
 * Rate limits: identity counts codes per phone and per client address. The website's server calls
 * it for every customer, so today the API counts every website customer as one client (Follow-ups:
 * identity should accept the website's `websiteServer` credential and its `X-Client-IP`, as
 * billing's payment-link operations do). The website sends neither until the contract does.
 *
 * No `import "server-only"`: proxy.ts refreshes tokens with this module.
 */

export type OtpChallenge = Schema<"OtpChallenge">;
export type SessionTokens = Schema<"SessionTokens">;
export type AccessToken = Schema<"AccessToken">;

export function requestSignInChallenge(
  connection: ApiConnection,
  market: string,
  body: Schema<"SignInChallengeRequest">,
): Promise<ApiResult<OtpChallenge>> {
  return callApi(connection, { operation: "requestSignInChallenge", method: "POST", path: "/api/v1/auth/otp/challenges", market, body });
}

export function verifySignInChallenge(
  connection: ApiConnection,
  market: string,
  body: Schema<"SignInVerificationRequest">,
): Promise<ApiResult<SessionTokens>> {
  return callApi(connection, { operation: "verifySignInChallenge", method: "POST", path: "/api/v1/auth/otp/verifications", market, body });
}

export function refreshTokens(connection: ApiConnection, market: string, body: Schema<"RefreshRequest">): Promise<ApiResult<SessionTokens>> {
  return callApi(connection, { operation: "refreshTokens", method: "POST", path: "/api/v1/auth/tokens/refresh", market, body });
}

export function signOut(connection: ApiConnection, market: string, accessToken: string): Promise<ApiResult<unknown>> {
  return callApi(connection, { operation: "signOut", method: "DELETE", path: "/api/v1/auth/sessions/current", market, accessToken });
}

export function requestStepUpChallenge(connection: ApiConnection, market: string, accessToken: string): Promise<ApiResult<OtpChallenge>> {
  return callApi(connection, { operation: "requestStepUpChallenge", method: "POST", path: "/api/v1/auth/step-up/challenges", market, accessToken });
}

export function verifyStepUpChallenge(
  connection: ApiConnection,
  market: string,
  accessToken: string,
  body: Schema<"StepUpVerificationRequest">,
): Promise<ApiResult<AccessToken>> {
  return callApi(connection, {
    operation: "verifyStepUpChallenge",
    method: "POST",
    path: "/api/v1/auth/step-up/verifications",
    market,
    accessToken,
    body,
  });
}
