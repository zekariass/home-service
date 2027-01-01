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

type Answer = ActionOutcome | ((formData: FormData) => ActionOutcome);

/** A fake server action answering with each outcome in turn, recording what it received. */
function answering(...outcomes: Answer[]) {
  const received: FormData[] = [];
  const action: ServerAction = async (_previous, formData) => {
    received.push(formData);
    const answer = outcomes[Math.min(received.length - 1, outcomes.length - 1)]!;
    return typeof answer === "function" ? answer(formData) : answer;
  };
  return { action, received };
}

/** The API could not be reached: the outcome of the attempt (its key) is not known, so it is owed a retry. */
const NETWORK: Answer = (formData) => ({ status: "failed", attempt: String(formData.get("idempotencyKey")), kind: "unavailable", retryable: true, correlationId: "corr-503", errors: [] });
/** 422 idempotency-key-reused: a final answer for that key. */
const REUSED: Answer = (formData) => ({ status: "failed", attempt: String(formData.get("idempotencyKey")), kind: "keyReused", retryable: false, correlationId: "corr-422", errors: [] });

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

function button(label: string): HTMLButtonElement {
  return [...container.querySelectorAll("button")].find((candidate) => candidate.textContent === label)!;
}

async function submit(label: string) {
  const button = [...container.querySelectorAll("button")].find((candidate) => candidate.textContent === label)!;
  await act(async () => {
    button.form!.requestSubmit(button);
  });
}

/** A contact the form will send: every forced choice made. */
function fillCall(direction = "OUTBOUND", outcome = "NO_ANSWER") {
  set('select[name="direction"]', direction);
  set('select[name="participant"]', `CUSTOMER:${CUSTOMER_ID}`);
  set('select[name="outcome"]', outcome);
}

describe("Log a contact", () => {
  it("repeats an attempt whose outcome is unknown with the same key and values, frozen, and makes a new key after a success", async () => {
    const { action, received } = answering(NETWORK, NETWORK, { status: "done", action: "logContact" }, { status: "done", action: "logContact" });
    await renderLog(action);
    fillCall();
    set('textarea[name="summary"]', "As first sent (test)");
    await submit("Log contact");
    // Frozen: the fields cannot change while the retry is owed, and only "Try again" sends.
    expect(container.querySelector("fieldset")!.disabled).toBe(true);
    expect(button("Log contact").disabled).toBe(true);
    expect(container.textContent).toContain("trying again cannot change them");
    set('textarea[name="summary"]', "Edited behind the freeze (test)");
    await submit("Try again");
    await submit("Try again");
    const keys = received.map((data) => data.get("idempotencyKey"));
    expect(keys[0]).toMatch(/^[A-Za-z0-9-]{16,64}$/);
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).toBe(keys[0]);
    expect(received.map((data) => data.get("summary"))).toEqual(["As first sent (test)", "As first sent (test)", "As first sent (test)"]);
    // The time "tomorrow" is counted from is the first attempt's, on every retry.
    expect(received[0]!.get("attemptedAt")).toMatch(/^[0-9]+$/);
    expect(received.map((data) => data.get("attemptedAt"))).toEqual([received[0]!.get("attemptedAt"), received[0]!.get("attemptedAt"), received[0]!.get("attemptedAt")]);
    expect(container.querySelector("fieldset")!.disabled).toBe(false);
    fillCall("INBOUND", "REACHED");
    await submit("Log contact");
    expect(received[3]!.get("idempotencyKey")).toMatch(/^[A-Za-z0-9-]{16,64}$/);
    expect(received[3]!.get("idempotencyKey")).not.toBe(keys[0]);
  });

  it("drops the key after idempotency-key-reused, so an edited contact is sent as a new one", async () => {
    const { action, received } = answering(REUSED, { status: "done", action: "logContact" });
    await renderLog(action);
    fillCall();
    set('textarea[name="summary"]', "First (test)");
    await submit("Log contact");
    expect(container.querySelector("fieldset")!.disabled).toBe(false);
    expect((document.activeElement as HTMLElement).getAttribute("role")).toBe("alert");
    set('textarea[name="summary"]', "Edited (test)");
    await submit("Log contact");
    expect(received[1]!.get("idempotencyKey")).not.toBe(received[0]!.get("idempotencyKey"));
    expect(received[1]!.get("summary")).toBe("Edited (test)");
  });

  it("keeps what was typed after a refusal, so the retry sends the same contact", async () => {
    const { action, received } = answering(NETWORK);
    await renderLog(action);
    fillCall("OUTBOUND", "BUSY");
    set('textarea[name="summary"]', "Line was busy (test)");
    await submit("Log contact");
    await submit("Try again");
    expect(received.map((data) => data.get("summary"))).toEqual(["Line was busy (test)", "Line was busy (test)"]);
    expect(container.querySelector<HTMLTextAreaElement>('textarea[name="summary"]')!.value).toBe("Line was busy (test)");
    expect((document.activeElement as HTMLElement).getAttribute("role")).toBe("alert");
  });

  it("makes the staff member say who was contacted", async () => {
    await renderLog(answering(NETWORK).action);
    const who = container.querySelector<HTMLSelectElement>('select[name="participant"]')!;
    expect(who.required).toBe(true);
    expect(who.value).toBe("");
  });

  it("sends the follow-up choice and the market the page was rendered for", async () => {
    const { action, received } = answering({ status: "done", action: "logContact", followUpTaskCreated: true });
    await renderLog(action);
    fillCall("OUTBOUND", "CALL_BACK_REQUESTED");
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
    const { action, received } = answering({ status: "failed", attempt: null, kind: "invalidInput", retryable: false, correlationId: "corr-422", errors: [{ pointer: "/ownerId", code: "owner_not_eligible" }] });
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
