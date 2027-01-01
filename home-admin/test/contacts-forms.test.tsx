// @vitest-environment jsdom
// The contact panel's and task page's forms in the browser (react-dom/client in jsdom), with fake
// server actions: the Idempotency-Key a retry reuses, the values a refusal keeps, and the notice
// that names owner_not_eligible.
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import { ActionNoticeProvider, type ServerAction } from "@/features/contacts/ActionForm";
import { LogContactForm } from "@/features/contacts/LogContactForm";
import type { ActionOutcome } from "@/features/contacts/outcome";
import { TaskActions } from "@/features/contacts/TaskActions";

import { CUSTOMER_ID, OTHER_STAFF_ID, RECORD, TASK_ID } from "./contacts-fixtures";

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

/** A fake server action answering with each outcome in turn, recording what it received. */
function answering(...outcomes: ActionOutcome[]) {
  const received: FormData[] = [];
  const action: ServerAction = async (_previous, formData) => {
    received.push(formData);
    return outcomes[Math.min(received.length - 1, outcomes.length - 1)]!;
  };
  return { action, received };
}

const NETWORK: ActionOutcome = { status: "failed", kind: "unavailable", correlationId: null, errors: [] };

async function renderLog(action: ServerAction) {
  await act(async () => {
    root.render(
      <ActionNoticeProvider locale="en">
        <LogContactForm locale="en" market={{ code: "ET", timeZone: "Africa/Addis_Ababa" }} record={RECORD} participants={[{ type: "CUSTOMER", id: CUSTOMER_ID }]} occurredAtDefault="2027-01-08T11:00" action={action} />
      </ActionNoticeProvider>,
    );
  });
}

function set(selector: string, value: string) {
  const element = container.querySelector<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>(selector)!;
  element.value = value;
}

async function submit(label: string) {
  const button = [...container.querySelectorAll("button")].find((candidate) => candidate.textContent === label)!;
  await act(async () => {
    button.form!.requestSubmit(button);
  });
}

describe("Log a contact", () => {
  it("reuses the Idempotency-Key on every retry of the same submit, and makes a new one after a success", async () => {
    const { action, received } = answering(NETWORK, NETWORK, { status: "done", action: "logContact" }, { status: "done", action: "logContact" });
    await renderLog(action);
    set('select[name="direction"]', "OUTBOUND");
    set('select[name="outcome"]', "NO_ANSWER");
    await submit("Log contact");
    await submit("Log contact");
    await submit("Log contact");
    const keys = received.map((data) => data.get("idempotencyKey"));
    expect(keys[0]).toMatch(/^[A-Za-z0-9-]{16,64}$/);
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).toBe(keys[0]);
    set('select[name="direction"]', "INBOUND");
    set('select[name="outcome"]', "REACHED");
    await submit("Log contact");
    expect(received[3]!.get("idempotencyKey")).toMatch(/^[A-Za-z0-9-]{16,64}$/);
    expect(received[3]!.get("idempotencyKey")).not.toBe(keys[0]);
  });

  it("keeps what was typed after a refusal, so the retry sends the same contact", async () => {
    const { action, received } = answering(NETWORK);
    await renderLog(action);
    set('select[name="direction"]', "OUTBOUND");
    set('select[name="outcome"]', "BUSY");
    set('textarea[name="summary"]', "Line was busy (test)");
    await submit("Log contact");
    await submit("Log contact");
    expect(received.map((data) => data.get("summary"))).toEqual(["Line was busy (test)", "Line was busy (test)"]);
    expect(container.querySelector<HTMLTextAreaElement>('textarea[name="summary"]')!.value).toBe("Line was busy (test)");
    expect((document.activeElement as HTMLElement).getAttribute("role")).toBe("alert");
  });

  it("sends the follow-up choice and the market the page was rendered for", async () => {
    const { action, received } = answering({ status: "done", action: "logContact", followUpTaskCreated: true });
    await renderLog(action);
    set('select[name="direction"]', "OUTBOUND");
    set('select[name="outcome"]', "CALL_BACK_REQUESTED");
    await act(async () => {
      container.querySelector<HTMLInputElement>('input[name="followUp"][value="tomorrow"]')!.click();
    });
    set('input[name="nextAction"]', "Call back (test)");
    await submit("Log contact");
    expect(Object.fromEntries(received[0]!.entries())).toMatchObject({ market: "ET", recordType: "booking.request", recordId: RECORD.recordId, followUp: "tomorrow", nextAction: "Call back (test)", participant: `CUSTOMER:${CUSTOMER_ID}` });
    expect(document.activeElement!.textContent).toContain("A follow-up task was created.");
  });

  it("hides the participant, direction and outcome for a note", async () => {
    await renderLog(answering(NETWORK).action);
    expect(container.querySelector('select[name="direction"]')).not.toBeNull();
    await act(async () => {
      const channel = container.querySelector<HTMLSelectElement>('select[name="channel"]')!;
      channel.value = "NOTE";
      channel.dispatchEvent(new Event("change", { bubbles: true }));
    });
    expect(container.querySelector('select[name="direction"]')).toBeNull();
    expect(container.querySelector('select[name="participant"]')).toBeNull();
    expect(container.querySelector('select[name="outcome"]')).toBeNull();
  });
});

describe("Reassign a task", () => {
  it("shows owner_not_eligible in the notice and at the field", async () => {
    const { action, received } = answering({ status: "failed", kind: "invalidInput", correlationId: "corr-422", errors: [{ pointer: "/ownerId", code: "owner_not_eligible" }] });
    const noop: ServerAction = async () => ({ status: "idle" });
    await act(async () => {
      root.render(
        <ActionNoticeProvider locale="en">
          <TaskActions locale="en" market="ET" taskId={TASK_ID} lockVersion={3} actions={{ complete: noop, reassign: action }} />
        </ActionNoticeProvider>,
      );
    });
    set('input[name="ownerId"]', OTHER_STAFF_ID);
    await submit("Reassign");
    expect(Object.fromEntries(received[0]!.entries())).toEqual({ market: "ET", taskId: TASK_ID, lockVersion: "3", ownerId: OTHER_STAFF_ID });
    const notice = document.activeElement as HTMLElement;
    expect(notice.getAttribute("role")).toBe("alert");
    expect(notice.textContent).toContain("Some details were not accepted");
    expect(notice.textContent).toContain("New owner: this staff member cannot own the task.");
    expect(notice.textContent).toContain("corr-422");
    const field = container.querySelector<HTMLInputElement>('input[name="ownerId"]')!;
    expect(field.getAttribute("aria-invalid")).toBe("true");
    expect(document.getElementById(field.getAttribute("aria-describedby")!)!.textContent).toContain("cannot own the task");
  });
});
