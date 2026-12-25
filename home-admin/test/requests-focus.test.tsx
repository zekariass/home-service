// @vitest-environment jsdom
// Focus after actions (WCAG 2.2: 2.4.3, 3.3.1, 4.1.3): after a form of the review page runs its
// server action, the page's notice announces the outcome and takes the keyboard focus, in the
// browser (react-dom/client in jsdom), with a fake server action.
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import { ActionForm, ActionNoticeProvider, type ServerAction } from "@/features/requests/ActionForm";
import type { ActionOutcome } from "@/features/requests/outcome";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let container: HTMLDivElement;
let root: Root;

beforeEach(() => {
  container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
});

afterEach(() => {
  act(() => root.unmount());
  container.remove();
});

async function submitWith(outcome: ActionOutcome): Promise<{ received: FormData[] }> {
  const received: FormData[] = [];
  const action: ServerAction = async (_previous, formData) => {
    received.push(formData);
    return outcome;
  };
  await act(async () => {
    root.render(
      <ActionNoticeProvider locale="en">
        <ActionForm action={action} hidden={{ market: "ET", offerId: "01a2c100-0000-7000-8000-0000000000b1", lockVersion: 7, offerVersion: 2 }}>
          {({ pending }) => (
            <button type="submit" disabled={pending}>
              Send offer v2
            </button>
          )}
        </ActionForm>
      </ActionNoticeProvider>,
    );
  });
  const button = container.querySelector("button")!;
  button.focus();
  await act(async () => {
    container.querySelector("form")!.requestSubmit(button);
  });
  return { received };
}

describe("Focus after an action", () => {
  it("moves the focus to the confirmation", async () => {
    const { received } = await submitWith({ status: "done", action: "send" });
    expect(received).toHaveLength(1);
    expect(Object.fromEntries(received[0]!.entries())).toEqual({ market: "ET", offerId: "01a2c100-0000-7000-8000-0000000000b1", lockVersion: "7", offerVersion: "2" });
    const notice = document.activeElement as HTMLElement;
    expect(notice.getAttribute("aria-label")).toBe("Result of the last action");
    expect(notice.getAttribute("role")).toBe("status");
    expect(notice.textContent).toContain("Offer sent to the customer");
  });

  it("moves the focus to the refusal, with its reason and the correlation ID", async () => {
    await submitWith({ status: "failed", kind: "sendStateConflict", correlationId: "corr-409", errors: [] });
    const notice = document.activeElement as HTMLElement;
    expect(notice.getAttribute("role")).toBe("alert");
    expect(notice.textContent).toContain("The offer could not be sent");
    expect(notice.textContent).toContain("save the draft again");
    expect(notice.textContent).toContain("corr-409");
  });

  it("leaves the focus where it was while nothing happened", async () => {
    await act(async () => {
      root.render(
        <ActionNoticeProvider locale="en">
          <button type="button">Elsewhere</button>
        </ActionNoticeProvider>,
      );
    });
    const button = container.querySelector("button")!;
    button.focus();
    expect(document.activeElement).toBe(button);
  });
});
