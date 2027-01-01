// @vitest-environment jsdom
// The operator's edits survive a refused submission: after the API refuses a form of the market
// set-up screens (for example a 422), the fields still show what was sent, so the operator can
// correct it and the "values are kept as sent" notice agrees with the screen. In the browser
// (react-dom/client in jsdom), with a fake server action.
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import type { ServerAction } from "@/features/market-setup/ActionForm";
import type { ActionOutcome } from "@/features/market-setup/outcome";
import { DraftForm } from "@/features/market-setup/SettingsForms";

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

const INITIAL = '{\n  "section": "payments"\n}';
const EDITED = '{\n  "section": "payments",\n  "feeTreatment": "ABSORBED"\n}';

function refused(retryable: boolean): ServerAction {
  return async (_previous, formData): Promise<ActionOutcome> => ({
    status: "failed",
    attempt: String(formData.get("idempotencyKey")),
    kind: retryable ? "unavailable" : "invalidInput",
    retryable,
    correlationId: "corr-422",
    errors: retryable ? [] : [{ pointer: "/content/feeTreatment", code: "invalid" }],
    items: [],
  });
}

async function editAndSubmit(action: ServerAction): Promise<{ content: HTMLTextAreaElement; summary: HTMLInputElement }> {
  await act(async () => {
    root.render(<DraftForm locale="en" market="XA" section="payments" version={{ versionId: "01a2c100-0000-7000-8000-0000000000d1", lockVersion: 3, changeSummary: "Old summary" }} initialContent={INITIAL} action={action} />);
  });
  const content = container.querySelector<HTMLTextAreaElement>('textarea[name="content"]')!;
  const summary = container.querySelector<HTMLInputElement>('input[name="changeSummary"]')!;
  expect(content.value).toBe(INITIAL);
  content.value = EDITED;
  summary.value = "Absorb the gateway fees";
  await act(async () => {
    container.querySelector("form")!.requestSubmit(container.querySelector<HTMLButtonElement>('button[type="submit"]')!);
  });
  return { content, summary };
}

describe("A refused submission keeps the operator's edits", () => {
  it("keeps the draft's content and change summary after a 422", async () => {
    const { content, summary } = await editAndSubmit(refused(false));
    expect(container.textContent).toContain("corr-422");
    expect(content.value).toBe(EDITED);
    expect(summary.value).toBe("Absorb the gateway fees");
  });

  it("keeps the values as sent while a retry is owed, as its notice says", async () => {
    const { content, summary } = await editAndSubmit(refused(true));
    expect(container.querySelector("fieldset")!.disabled).toBe(true);
    expect(content.value).toBe(EDITED);
    expect(summary.value).toBe("Absorb the gateway fees");
  });

  it("resets the fields to the page's values once the action is done", async () => {
    const { content, summary } = await editAndSubmit(async (_previous, formData) => ({ status: "done", attempt: String(formData.get("idempotencyKey")) }));
    expect(content.value).toBe(INITIAL);
    expect(summary.value).toBe("Old summary");
  });

  it("sends the edited values, with an Idempotency-Key", async () => {
    const received: FormData[] = [];
    const action: ServerAction = async (previous, formData) => {
      received.push(formData);
      return refused(false)(previous, formData);
    };
    await editAndSubmit(action);
    expect(received).toHaveLength(1);
    expect(received[0]!.get("content")).toBe(EDITED);
    expect(received[0]!.get("changeSummary")).toBe("Absorb the gateway fees");
    expect(received[0]!.get("versionId")).toBe("01a2c100-0000-7000-8000-0000000000d1");
    expect(String(received[0]!.get("idempotencyKey"))).toMatch(/^[0-9a-f-]{36}$/);
  });
});
