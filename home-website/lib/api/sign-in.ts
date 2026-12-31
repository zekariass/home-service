import "server-only";

import type { Schema } from "@home-service/api-client";

import { callApi, type ApiConnection, type ApiResult } from "./http";
import type { AccessToken, OtpChallenge, SessionTokens } from "./identity";
import { websiteServerCredential } from "./website-server";

/*
 * Identity's code operations (identity.yaml): sending and verifying a sign-in code (a resend is a
 * new challenge) and a step-up code. Identity limits them per phone and per client (file header
 * "PER-CLIENT LIMITS"). The website's server calls them for every visitor, so each call carries
 * the website server's credential (X-Service-Key) and the visitor's address (X-Client-IP), as the
 * payment-link calls do (lib/api/service-key.ts explains the two settings). Without them identity
 * would count every visitor as the website's one address, so one visitor could use up everyone's
 * budget. Neither value is ever logged; lib/api/http.ts logs the operation, status and
 * correlation ID only.
 *
 * Server-only, unlike lib/api/identity.ts, which proxy.ts imports for the refresh: the refresh is
 * not limited per client (identity.yaml), so it needs no credential.
 */

export async function requestSignInChallenge(
  connection: ApiConnection,
  market: string,
  body: Schema<"SignInChallengeRequest">,
): Promise<ApiResult<OtpChallenge>> {
  return callApi(connection, {
    operation: "requestSignInChallenge",
    method: "POST",
    path: "/api/v1/auth/otp/challenges",
    market,
    body,
    websiteServer: await websiteServerCredential(),
  });
}

export async function verifySignInChallenge(
  connection: ApiConnection,
  market: string,
  body: Schema<"SignInVerificationRequest">,
): Promise<ApiResult<SessionTokens>> {
  return callApi(connection, {
    operation: "verifySignInChallenge",
    method: "POST",
    path: "/api/v1/auth/otp/verifications",
    market,
    body,
    websiteServer: await websiteServerCredential(),
  });
}

export async function requestStepUpChallenge(connection: ApiConnection, market: string, accessToken: string): Promise<ApiResult<OtpChallenge>> {
  return callApi(connection, {
    operation: "requestStepUpChallenge",
    method: "POST",
    path: "/api/v1/auth/step-up/challenges",
    market,
    accessToken,
    websiteServer: await websiteServerCredential(),
  });
}

export async function verifyStepUpChallenge(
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
    websiteServer: await websiteServerCredential(),
  });
}
