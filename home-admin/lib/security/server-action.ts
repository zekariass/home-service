import "server-only";

import { headers } from "next/headers";

import { isSameOriginRequest, originPolicy } from "./origin";

/*
 * Every server action of the admin console is wrapped in sameOriginAction. proxy.ts already
 * refuses a post from another origin or without one; this repeats the check inside the action,
 * from the request's own headers, so it holds whatever path the post was sent to and whatever the
 * proxy's matcher covers. test/server-actions.test.ts fails when an exported action is not wrapped.
 */

export class CrossOriginActionError extends Error {
  constructor() {
    super("A server action was refused: the request did not come from the admin console's own origin");
    this.name = "CrossOriginActionError";
  }
}

/** Throws CrossOriginActionError unless the current request comes from the console's own origin. */
export async function assertSameOriginAction(): Promise<void> {
  if (!isSameOriginRequest(await headers(), originPolicy())) throw new CrossOriginActionError();
}

/** The action, run only after the same-origin check. */
export function sameOriginAction<Args extends unknown[], Result>(action: (...args: Args) => Promise<Result>): (...args: Args) => Promise<Result> {
  return async (...args: Args): Promise<Result> => {
    await assertSameOriginAction();
    return action(...args);
  };
}
