// @vitest-environment jsdom
import { act } from "react";
import { hydrateRoot } from "react-dom/client";
import { renderToString } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";

/*
 * The code step's resend button (features/sign-in/CodeForm.tsx): enabled in the server's HTML, so
 * it works without JavaScript; once hydrated it waits for the countdown.
 */

vi.mock("@/features/sign-in/actions", () => ({ resendCode: async () => ({}), verifyCode: async () => ({}) }));

const { CodeForm } = await import("@/features/sign-in/CodeForm");

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

function resendButton(container: HTMLElement): HTMLButtonElement {
  const button = [...container.querySelectorAll("button")].find((candidate) => candidate.textContent === "Send a new code");
  if (button === undefined) throw new Error("no resend button");
  return button;
}

afterEach(() => {
  document.body.innerHTML = "";
});

describe("the resend button", () => {
  it("is enabled without JavaScript, and waits for the countdown once the page is hydrated", async () => {
    const form = <CodeForm locale="en" codeLength={6} resendInSeconds={42} resent={false} />;
    const container = document.createElement("div");
    container.innerHTML = renderToString(form);
    document.body.append(container);
    expect(resendButton(container).disabled).toBe(false);
    expect(container.textContent).toContain("You can ask for a new code in 42 seconds.");

    await act(async () => {
      hydrateRoot(container, form);
    });

    expect(resendButton(container).disabled).toBe(true);
    expect(resendButton(container).getAttribute("aria-disabled")).toBe("true");
  });

  it("is enabled after hydration once there is nothing to wait for", async () => {
    const form = <CodeForm locale="en" codeLength={6} resendInSeconds={0} resent={false} />;
    const container = document.createElement("div");
    container.innerHTML = renderToString(form);
    document.body.append(container);

    await act(async () => {
      hydrateRoot(container, form);
    });

    expect(resendButton(container).disabled).toBe(false);
  });
});
