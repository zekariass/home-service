import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

import { PERMISSIONS, catalogueAbilities, type Viewer } from "@/features/catalogue/access";
import { ActionFormFields, RetryNotice, type ServerAction } from "@/features/catalogue/ActionForm";
import { FormVersionView } from "@/features/catalogue/FormVersionView";
import { IDLE, type ActionOutcome } from "@/features/catalogue/outcome";
import { NewPriceBookView, PriceBookLoading, PriceBookVersionView } from "@/features/catalogue/PriceBookVersionView";
import type { ProblemKind } from "@/features/catalogue/problems";
import { ReviewView } from "@/features/catalogue/ReviewView";
import { CatalogueLoading, ServicesView } from "@/features/catalogue/ServicesView";
import { ServiceView } from "@/features/catalogue/ServiceView";
import { TestRunView } from "@/features/catalogue/TestRunView";
import { ProblemBanner } from "@/features/catalogue/ui";
import { PriceBookEditor } from "@/features/catalogue/PriceBookEditor";
import { blankDraft, emptyRule } from "@/features/catalogue/price-book-model";

import { inEffect, MAKER_ID, pending, SERVICE_CODE, service, summary, testRun, V2_ID, version } from "./catalogue-fixtures";

vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh: () => undefined }) }));

const action: ServerAction = async () => IDLE;
const actions = { save: action, submit: action, withdraw: action, discard: action, cancel: action };
const market = { code: "ET", name: "Ethiopia", timeZone: "Africa/Addis_Ababa" };
const now = new Date("2027-01-25T00:00:00Z");

const VIEW = [PERMISSIONS.viewServices, PERMISSIONS.viewPriceBooks];
const maker: Viewer = { permissions: [...VIEW, PERMISSIONS.managePriceBooks], staffId: null, madeVersionIds: [V2_ID] };
const checker: Viewer = { permissions: [...VIEW, PERMISSIONS.approvePriceBooks], staffId: null, madeVersionIds: [] };

/** The button with this label: its opening tag. */
function button(html: string, label: string): string {
  const index = html.indexOf(`>${label}</button>`);
  expect(index, `button "${label}"`).toBeGreaterThan(-1);
  return html.slice(html.lastIndexOf("<button", index), index);
}

const loadedVersion = (item = version(), run = testRun()) =>
  ({ kind: "loaded", service, version: item, versions: [summary(inEffect), summary(item)], run, compareWith: inEffect }) as const;

describe("Services list", () => {
  it("lists the services with the form in effect and the illustrative marker", () => {
    const html = renderToStaticMarkup(
      <ServicesView locale="en" marketName="Ethiopia" state={{ kind: "loaded", services: [service] }} />,
    );
    expect(html).toContain("Services in Ethiopia");
    expect(html).toContain("House cleaning");
    expect(html).toContain("Form v1");
    expect(html).toContain("Sample prices");
    expect(html).toContain(`href="/catalogue/${SERVICE_CODE}"`);
  });

  it("shows the empty state", () => {
    const html = renderToStaticMarkup(<ServicesView locale="en" marketName="Ethiopia" state={{ kind: "loaded", services: [] }} />);
    expect(html).toContain("No services in this market");
    expect(html).not.toContain("<table");
  });

  it("shows the error state with the correlation ID", () => {
    const html = renderToStaticMarkup(<ServicesView locale="en" marketName="Ethiopia" state={{ kind: "failed", status: 500, correlationId: "corr-500" }} />);
    expect(html).toContain('role="alert"');
    expect(html).toContain("We could not load this page");
    expect(html).toContain("Error reference corr-500");
    expect(html).toContain("Try again");
  });

  it("shows loading skeletons", () => {
    expect(renderToStaticMarkup(<CatalogueLoading locale="en" />)).toContain('role="status"');
    expect(renderToStaticMarkup(<PriceBookLoading locale="en" />)).toContain('aria-label="Loading the service configuration"');
  });

  it("is translated into Amharic", () => {
    const html = renderToStaticMarkup(<ServicesView locale="am" marketName="ኢትዮጵያ" state={{ kind: "loaded", services: [] }} />);
    expect(html).toContain("በዚህ ገበያ ምንም አገልግሎት የለም");
  });
});

describe("Service page", () => {
  const state = { kind: "loaded", service, formVersions: [], priceBookVersions: [summary(inEffect), summary(pending)] } as const;

  it("lists the price book versions with their statuses, and offers no new draft while one is open", () => {
    const html = renderToStaticMarkup(
      <ServiceView locale="en" state={state} abilities={catalogueAbilities(maker.permissions)} timeZone={market.timeZone} now={now} serviceCode={SERVICE_CODE} />,
    );
    expect(html).toContain("v1 in effect");
    expect(html).toContain("v2 awaiting approval");
    expect(html).not.toContain("New price book draft");
  });

  it("hides the price books from staff who may not see them", () => {
    const html = renderToStaticMarkup(
      <ServiceView
        locale="en"
        state={{ ...state, priceBookVersions: null }}
        abilities={catalogueAbilities([PERMISSIONS.viewServices])}
        timeZone={market.timeZone}
        now={now}
        serviceCode={SERVICE_CODE}
      />,
    );
    expect(html).not.toContain("Price book versions");
  });
});

describe("Price book draft", () => {
  it("opens the editor with the test run, the comparison and the request card", () => {
    const html = renderToStaticMarkup(
      <PriceBookVersionView
        locale="en"
        state={loadedVersion()}
        abilities={catalogueAbilities(maker.permissions)}
        viewer={maker}
        market={market}
        now={now}
        actions={actions}
        serviceCode={SERVICE_CODE}
      />,
    );
    expect(html).toContain("v2 draft");
    expect(html).toContain("Compare v1 with v2");
    expect(html).toContain("Price test cases");
    expect(html).toContain("ETB 650.00");
    expect(html).toContain('data-outcome="PASSED"');
    expect(html).toContain('data-outcome="CHANGED"');
    expect(html).toContain("1 of 1 pass");
    expect(html).toContain("Sent and accepted offers keep their price");
    expect(button(html, "Request approval to publish")).not.toContain("disabled");
    expect(html).toContain('name="lockVersion" value="3"');
    // Every form names the market the page was rendered for (actions.ts refuses another).
    expect(html.match(/name="market" value="ET"/g)?.length).toBeGreaterThanOrEqual(3);
    expect(html).toContain("Sample prices");
  });

  it("disables the request while the version's own cases fail, and names them", () => {
    const html = renderToStaticMarkup(
      <PriceBookVersionView
        locale="en"
        state={loadedVersion(version(), testRun("CHANGED"))}
        abilities={catalogueAbilities(maker.permissions)}
        viewer={maker}
        market={market}
        now={now}
        actions={actions}
        serviceCode={SERVICE_CODE}
      />,
    );
    expect(html).toContain("Cannot request approval yet");
    expect(html).toContain("These test cases fail: two-bedrooms.");
    expect(button(html, "Request approval to publish")).toContain("disabled");
  });

  it("shows the draft read-only to staff who may not manage price books", () => {
    const html = renderToStaticMarkup(
      <PriceBookVersionView
        locale="en"
        state={loadedVersion()}
        abilities={catalogueAbilities(checker.permissions)}
        viewer={checker}
        market={market}
        now={now}
        actions={actions}
        serviceCode={SERVICE_CODE}
      />,
    );
    expect(html).not.toContain("Save draft");
    expect(html).not.toContain("Request approval to publish");
    expect(html).toContain("Only staff who may manage price books");
  });

  it("starts a new draft from the version in effect", () => {
    const html = renderToStaticMarkup(
      <NewPriceBookView
        locale="en"
        state={{ kind: "loaded", service, versions: [summary(inEffect)], startFrom: inEffect }}
        currency="ETB"
        marketCode="ET"
        now={now}
        actions={{ save: action }}
        serviceCode={SERVICE_CODE}
      />,
    );
    expect(html).toContain("Starts as a copy of version 1");
    expect(html).toContain('value="300.00"');
    expect(button(html, "Create draft")).not.toContain("disabled");
  });
});

describe("Version awaiting approval", () => {
  it("links a checker to the review and lets the maker withdraw", () => {
    const forChecker = renderToStaticMarkup(
      <PriceBookVersionView locale="en" state={loadedVersion(pending)} abilities={catalogueAbilities(checker.permissions)} viewer={checker} market={market} now={now} actions={actions} serviceCode={SERVICE_CODE} />,
    );
    expect(forChecker).toContain(`/catalogue/${SERVICE_CODE}/price-book/${V2_ID}/review`);
    expect(forChecker).not.toContain("Withdraw and edit");

    // A maker who may also approve price books still may not decide on their own version.
    const makerAndChecker: Viewer = { ...maker, permissions: [...maker.permissions, PERMISSIONS.approvePriceBooks] };
    const forMaker = renderToStaticMarkup(
      <PriceBookVersionView
        locale="en"
        state={loadedVersion(pending)}
        abilities={catalogueAbilities(makerAndChecker.permissions)}
        viewer={makerAndChecker}
        market={market}
        now={now}
        actions={actions}
        serviceCode={SERVICE_CODE}
      />,
    );
    expect(forMaker).not.toContain("/review");
    expect(forMaker).toContain("You made this version, so another person must decide.");
    expect(forMaker).toContain("Withdraw and edit");
  });

  it("offers to cancel a scheduled version", () => {
    const scheduled = version({ status: "PUBLISHED", effectiveFrom: "2027-02-01T06:00:00Z" });
    const html = renderToStaticMarkup(
      <PriceBookVersionView locale="en" state={loadedVersion(scheduled, testRun())} abilities={catalogueAbilities(maker.permissions)} viewer={maker} market={market} now={now} actions={actions} serviceCode={SERVICE_CODE} />,
    );
    expect(html).toContain("v2 scheduled");
    expect(html).toContain("Cancel scheduled version");
  });
});

describe("Checker's review", () => {
  const render = (viewer: Viewer, run = testRun()) =>
    renderToStaticMarkup(
      <ReviewView locale="en" state={loadedVersion(pending, run)} viewer={viewer} timeZone={market.timeZone} marketCode="ET" now={now} decide={action} serviceCode={SERVICE_CODE} versionId={V2_ID} />,
    );

  it("shows the submission, the price changes and the comparison, and sends what was reviewed", () => {
    const html = render(checker);
    expect(html).toContain("Feb 1, 2027, 09:00 (Africa/Addis_Ababa)");
    expect(html).toContain("Prices change");
    expect(html).toContain("Compare v1 with v2");
    expect(html).toContain(`name="reviewedSubmission" value="${pending.submissionId}"`);
    expect(html).toContain(`name="reviewedTestRun" value="${testRun().fingerprint}"`);
    expect(button(html, "Approve and publish")).not.toContain("disabled");
    expect(button(html, "Reject with reason")).not.toContain("disabled");
    expect(html).toContain('name="market" value="ET"');
  });

  it("disables the decision for the version's creator or editor", () => {
    const html = render({ ...checker, madeVersionIds: [V2_ID] });
    expect(button(html, "Approve and publish")).toContain("disabled");
    expect(button(html, "Reject with reason")).toContain("disabled");
    expect(html).toContain("You made this version, so another person must decide.");
  });

  it("disables the decision for the submitter and for staff without the approve permission", () => {
    expect(button(render({ ...checker, staffId: MAKER_ID }), "Approve and publish")).toContain("disabled");
    const html = render({ ...checker, permissions: VIEW });
    expect(button(html, "Approve and publish")).toContain("disabled");
    expect(html).toContain("do not include approving price books");
  });

  it("cannot approve without a test run, but can still reject", () => {
    const html = render(checker, { kind: "failed", status: 503, correlationId: "corr-run" } as never);
    expect(html).toContain("Error reference corr-run");
    expect(button(html, "Approve and publish")).toContain("disabled");
    expect(button(html, "Reject with reason")).not.toContain("disabled");
  });
});

describe("Test run", () => {
  it("shows pass and fail with the expected and computed totals as sent", () => {
    const html = renderToStaticMarkup(<TestRunView locale="en" run={testRun("CHANGED")} />);
    expect(html).toContain("ETB 7,200.00");
    expect(html).toContain("ETB 650.00");
    expect(html).toContain("Fail: price changed");
    expect(html).toContain("Case of v1: today’s price");
    expect(html).toContain("× 2");
    expect(html).not.toContain("developer text");
  });
});

describe("Problems", () => {
  const failed = (kind: ProblemKind | "invalidForm" | "marketChanged", extra: Partial<ActionOutcome> = {}): ActionOutcome =>
    ({ status: "failed", attempt: "k", kind, retryable: false, correlationId: "corr-p", errors: [], testRun: null, ...extra }) as ActionOutcome;

  const titles: [ProblemKind | "marketChanged", string][] = [
    ["concurrentChange", "Someone else changed this version"],
    ["submissionChanged", "The request for approval changed since you reviewed it"],
    ["testRunChanged", "The test results changed since you reviewed them"],
    ["testCasesFailed", "Some price test cases fail"],
    ["effectiveTimePassed", "The effective time has passed"],
    ["forbidden", "You may not do this"],
    ["stateConflict", "This version can no longer do that"],
    ["openVersion", "Another version is already open"],
    ["idempotencyKeyReused", "This request was already sent with other details"],
    ["unavailable", "The service did not answer"],
    ["marketChanged", "The market changed"],
  ];

  it.each(titles)("translates %s", (kind, title) => {
    const html = renderToStaticMarkup(<ProblemBanner locale="en" outcome={failed(kind)} />);
    expect(html).toContain(title);
    expect(html).toContain("Error reference corr-p");
  });

  it("words the decision's effective-time-passed for the checker, and a reused key without claiming nothing changed", () => {
    const passed = renderToStaticMarkup(<ProblemBanner locale="en" outcome={failed("effectiveTimePassed")} />);
    expect(passed).toContain("The maker must withdraw it and send it again with a new time.");
    const reused = renderToStaticMarkup(<ProblemBanner locale="en" outcome={failed("idempotencyKeyReused")} />);
    expect(reused).toContain("that earlier attempt may have gone through");
    expect(reused).not.toContain("Nothing was changed");
    expect(renderToStaticMarkup(<ProblemBanner locale="en" outcome={failed("marketChanged")} />)).toContain("Nothing was sent. Reload the page");
  });

  it("gives known field codes their own messages", () => {
    const html = renderToStaticMarkup(
      <ProblemBanner
        locale="en"
        outcome={failed("invalidInput", {
          errors: [
            { pointer: "/content/dimensions/rooms", code: "dimension_not_in_form" },
            { pointer: "/definition/questions/1/showIf/question", code: "unknown_question" },
            { pointer: "/effectiveFrom", code: "ambiguous_time" },
            { pointer: "/effectiveFrom", code: "nonexistent_time" },
          ],
        })}
      />,
    );
    expect(html).toContain("does not give this pricing dimension");
    expect(html).toContain("a question that does not come earlier in the form");
    expect(html).toContain("occurs twice");
    expect(html).toContain("the clocks skip it");
    expect(html).not.toContain("Not accepted (");
  });

  it("explains a frozen retry and offers to send the same details again", () => {
    const html = renderToStaticMarkup(<RetryNotice locale="en" pending={false} />);
    expect(html).toContain("the details are kept as they were sent");
    expect(button(html, "Try again")).not.toContain("disabled");
    expect(renderToStaticMarkup(<RetryNotice locale="am" pending />)).toContain("እንደገና ይሞክሩ");
  });

  it("lists each refused field with its message", () => {
    const html = renderToStaticMarkup(
      <ProblemBanner locale="en" outcome={failed("invalidInput", { errors: [{ pointer: "/content/rules/0/amount", code: "invalid_amount" }, { pointer: "/x", code: "something_new" }] })} />,
    );
    expect(html).toContain("Enter an amount of 0 or more");
    expect(html).toContain("Not accepted (something_new) at /x");
  });

  it("shows nothing before an answer, and is translated into Amharic", () => {
    expect(renderToStaticMarkup(<ProblemBanner locale="en" outcome={IDLE} />)).toBe("");
    expect(renderToStaticMarkup(<ProblemBanner locale="am" outcome={failed("concurrentChange")} />)).toContain("ሌላ ሰው ይህን ስሪት ቀይሮታል");
  });
});

describe("Form version", () => {
  const formVersion = {
    serviceCode: SERVICE_CODE,
    version: 2,
    versionId: V2_ID,
    status: "DRAFT",
    lockVersion: 1,
    inEffect: false,
    contentHash: "aa".repeat(32),
    createdAt: "2027-01-20T08:00:00Z",
    updatedAt: "2027-01-20T08:00:00Z",
    definition: { questions: [{ id: "bedrooms", type: "number", required: true, dimension: "bedrooms", min: 1, max: 10, unit: "room" }], ui: {} },
  } as never;

  it("shows the questions, the editor and the publication with the prices caveat", () => {
    const html = renderToStaticMarkup(
      <FormVersionView
        locale="en"
        state={{ kind: "loaded", service, version: formVersion, versions: [] }}
        abilities={catalogueAbilities([PERMISSIONS.viewServices, PERMISSIONS.manageForms, PERMISSIONS.publishForms])}
        timeZone={market.timeZone}
        marketCode="ET"
        now={now}
        actions={{ save: action, publish: action, discard: action }}
        serviceCode={SERVICE_CODE}
        isNew={false}
      />,
    );
    expect(html).toContain("v2 draft");
    expect(html).toContain("bedrooms");
    expect(html).toContain("Prices can change");
    expect(html).toContain("Publish form");
    expect(html).toContain("Save draft");
  });

  it("does not offer publication without the publish permission", () => {
    const html = renderToStaticMarkup(
      <FormVersionView
        locale="en"
        state={{ kind: "loaded", service, version: formVersion, versions: [] }}
        abilities={catalogueAbilities([PERMISSIONS.viewServices, PERMISSIONS.manageForms])}
        timeZone={market.timeZone}
        marketCode="ET"
        now={now}
        actions={{ save: action, publish: action, discard: action }}
        serviceCode={SERVICE_CODE}
        isNew={false}
      />,
    );
    expect(html).not.toContain("Publish form");
  });
});

describe("Price book editor", () => {
  it("offers no preselected tax inclusivity: the maker must choose", () => {
    const draft = { ...blankDraft("ETB", ["regular"]), rules: [{ ...emptyRule("TAX"), code: "vat" }] };
    const html = renderToStaticMarkup(<PriceBookEditor locale="en" draft={draft} errors={[]} onChange={() => undefined} serviceVariants={["regular"]} />);
    const select = html.slice(html.indexOf(">Tax</label>"));
    const options = select.slice(0, select.indexOf("</select>"));
    expect(options).toMatch(/<option value="" selected="">Choose…<\/option>/);
    expect(options).not.toMatch(/value="(true|false)" selected=""/);
  });
});

describe("Action form", () => {
  const owed: ActionOutcome = { status: "failed", attempt: "k", kind: "unavailable", retryable: true, correlationId: null, errors: [], testRun: null };
  const render = (frozen: boolean, pending = false) =>
    renderToStaticMarkup(
      <ActionFormFields locale="en" hidden={{ market: "ET" }} pending={pending} frozen={frozen} outcome={frozen ? owed : IDLE}>
        {() => <input name="note" />}
      </ActionFormFields>,
    );

  it("freezes its fields while a retry is owed, and offers the retry", () => {
    const html = render(true);
    expect(html).toMatch(/<fieldset disabled=""[^>]*><input name="note"\/><\/fieldset>/);
    expect(button(html, "Try again")).not.toContain("disabled");
  });

  it("leaves its fields editable otherwise, and disables them while the action runs", () => {
    const html = render(false);
    expect(html).toMatch(/<fieldset class="[^"]*"><input name="note"\/><\/fieldset>/);
    expect(html).not.toContain("Try again");
    expect(render(false, true)).toContain('<fieldset disabled=""');
  });
});
