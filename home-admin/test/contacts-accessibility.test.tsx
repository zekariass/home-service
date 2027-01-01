// @vitest-environment jsdom
// WCAG 2.2 AA on the contact panel and "My follow-up tasks" (P1.G1-2): axe-core's WCAG 2.0, 2.1
// and 2.2 A and AA rules, in English and Amharic, as in test/requests-accessibility.test.tsx.
// Colour contrast needs a real layout engine; the design tokens' contrast test checks the pairs.
import axe from "axe-core";
import type { ReactElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { contactAbilities, PERMISSIONS } from "@/features/contacts/access";
import type { ServerAction } from "@/features/contacts/ActionForm";
import { ContactPanel } from "@/features/contacts/ContactPanel";
import { panelParams, taskParams, type PanelState } from "@/features/contacts/load";
import { MyTasksView, TasksLoading } from "@/features/contacts/MyTasksView";
import { IDLE } from "@/features/contacts/outcome";

import { contact, CUSTOMER_ID, RECORD, REQUEST_ID, task, timelineItem } from "./contacts-fixtures";

HTMLCanvasElement.prototype.getContext = (() => null) as typeof HTMLCanvasElement.prototype.getContext;

const TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22a", "wcag22aa"];

type Locale = "en" | "am";

const action: ServerAction = async () => IDLE;
const everything = contactAbilities(Object.values(PERMISSIONS));
const state: PanelState = {
  timeline: { kind: "loaded", items: [timelineItem(), timelineItem({ id: "01a2c100-0000-7000-8000-000000000202", reasonGiven: true })], nextCursor: "t2", relatedRecordsTruncated: true },
  contacts: { kind: "loaded", items: [contact()], nextCursor: null },
};

const PAGES: Record<string, (locale: Locale) => ReactElement> = {
  "contact panel": (locale) => (
    <ContactPanel
      locale={locale}
      record={RECORD}
      market={{ code: "ET", timeZone: "Africa/Addis_Ababa" }}
      abilities={everything}
      state={state}
      params={panelParams({})}
      basePath={`/requests/${REQUEST_ID}`}
      participants={[{ type: "CUSTOMER", id: CUSTOMER_ID }]}
      occurredAtDefault="2027-01-08T11:00"
      logContact={action}
    />
  ),
  "my tasks": (locale) => (
    <MyTasksView locale={locale} marketName="Ethiopia" market="ET" params={taskParams({})} state={{ kind: "loaded", items: [task({ overdue: true }), task({ id: "01a2c100-0000-7000-8000-0000000000e2" })], nextCursor: "n2" }} abilities={everything} actions={{ complete: action, reassign: action }} />
  ),
  "my tasks, loading": (locale) => <TasksLoading locale={locale} />,
};

function page(locale: Locale, element: ReactElement): string {
  return `<!DOCTYPE html><html lang="${locale}"><head><title>Admin</title></head><body><main>${renderToStaticMarkup(element)}</main></body></html>`;
}

async function violationsOf(html: string) {
  document.open();
  document.write(html);
  document.close();
  const results = await axe.run(document, { runOnly: { type: "tag", values: TAGS }, rules: { "color-contrast": { enabled: false } } });
  return results.violations.map((violation) => `${violation.id}: ${violation.nodes.map((node) => node.target.join(" ")).join(", ")}`);
}

describe.each(["en", "am"] as const)("WCAG 2.2 AA (%s)", (locale) => {
  it.each(Object.keys(PAGES))("%s has no violations", async (name) => {
    expect(await violationsOf(page(locale, PAGES[name]!(locale)))).toEqual([]);
    expect(document.querySelectorAll("main *").length).toBeGreaterThan(5);
  });
});
