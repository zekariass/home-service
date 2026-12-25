// @vitest-environment jsdom
// Focus after actions (WCAG 2.2: 2.4.3, 3.3.1, 4.1.3): after a form of the review page runs its
// server action, the page's notice announces the outcome and takes the keyboard focus, in the
// browser (react-dom/client in jsdom), with a fake server action.
import { act, useState } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import { ActionForm, ActionNoticeProvider, type ServerAction } from "@/features/requests/ActionForm";
import { IDLE, type ActionOutcome } from "@/features/requests/outcome";
import { OfferWorkspace } from "@/features/requests/OfferWorkspace";
import { draftDefaults } from "@/features/requests/offer-model";

import { offer, offerVersion, request, REQUEST_ID } from "./requests-fixtures";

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

  it("announces a done action whose form is gone after the page renders again", async () => {
    // As after refresh(): the result comes with a render in which the form no longer exists
    // (its action no longer applies, or the builder is remounted for the new draft).
    function Page({ action }: { action: ServerAction }) {
      const [shown, setShown] = useState(true);
      const hideAfter: ServerAction = async (previous, formData) => {
        const result = await action(previous, formData);
        setShown(false);
        return result;
      };
      return (
        <ActionNoticeProvider locale="en">
          {shown ? (
            <ActionForm action={hideAfter} hidden={{ market: "ET" }}>
              {() => <button type="submit">Start review</button>}
            </ActionForm>
          ) : (
            <p>Under review</p>
          )}
        </ActionNoticeProvider>
      );
    }
    await act(async () => {
      root.render(<Page action={async () => ({ status: "done", action: "startReview" })} />);
    });
    const button = container.querySelector("button")!;
    button.focus();
    await act(async () => {
      container.querySelector("form")!.requestSubmit(button);
    });
    expect(container.querySelector("form")).toBeNull();
    const notice = document.activeElement as HTMLElement;
    expect(notice).not.toBe(document.body);
    expect(notice.getAttribute("aria-label")).toBe("Result of the last action");
    expect(notice.textContent).toContain("Review started");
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

describe("Unsaved edits in the offer builder", () => {
  it("disables sending and marks the price stale once a field changes", async () => {
    const draft = offerVersion();
    const action: ServerAction = async () => IDLE;
    await act(async () => {
      root.render(
        <ActionNoticeProvider locale="en">
          <OfferWorkspace
            locale="en"
            market="ET"
            requestId={REQUEST_ID}
            offer={{ id: offer().id, reference: offer().reference, lockVersion: 7 }}
            draft={draft}
            sent={null}
            defaults={draftDefaults(request(), draft)}
            offered={{ createOffer: false, updateDraft: true, sendDraft: true, sendBlockedByClarification: false, discardDraft: true, revise: false, withdrawSent: false }}
            actions={{ createOffer: action, updateDraft: action, send: action, withdraw: action, revise: action }}
          />
        </ActionNoticeProvider>,
      );
    });
    const send = () => [...container.querySelectorAll("button")].find((button) => button.textContent === "Send offer v1")!;
    expect(send().disabled).toBe(false);
    expect(container.textContent).not.toContain("You changed the offer since this price was calculated");
    await act(async () => {
      container.querySelector<HTMLInputElement>('input[name="conditions"][value="URGENT"]')!.click();
    });
    expect(send().disabled).toBe(true);
    expect(container.textContent).toContain("Save the draft first");
    expect(container.textContent).toContain("You changed the offer since this price was calculated");
  });
});
