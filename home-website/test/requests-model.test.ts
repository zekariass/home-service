import { describe, expect, it } from "vitest";

import { acceptableVersionOf, canRespond, canWithdraw, requestSteps, shownVersionOf, showsOfferDue } from "@/features/requests/model";
import { bookingErrorOf, readText, requestPageStatus, wholeNumberOf } from "@/features/requests/outcome";
import { scheduleText } from "@/features/requests/text";
import { BOOKING_PROBLEMS } from "@/lib/api/booking";
import { PROBLEM_TYPES, type ApiProblem } from "@/lib/api/http";
import { formatDecimal, formatMoney } from "@/lib/format/money";
import { DEFAULT_DISPLAY, endTime, remaining, weekdaysText } from "@/lib/format/when";

import { offer, requestClarification, requestUnderReview, sentVersion } from "./booking-fixtures";
import { NOW } from "./fixtures";

const problem = (status: number | null, type: string | null = null, extra: Partial<ApiProblem> = {}): ApiProblem => ({ status, type, correlationId: "c-1", retryAfterSeconds: null, errors: [], ...extra });

describe("money is shown exactly as the API sent it", () => {
  it("groups the whole part and keeps the fraction, without floating point", () => {
    expect(formatMoney("en", { amount: "8370.00", currency: "ETB" })).toBe("ETB 8,370.00");
    // Beyond what a double can hold exactly.
    expect(formatDecimal("en", "12345678901234567.89")).toBe("12,345,678,901,234,567.89");
    expect(formatMoney("en", { amount: "85000", currency: "UGX" })).toBe("UGX 85,000");
    expect(formatDecimal("en", "-0.50")).toBe("-0.50");
  });

  it("shows a value that is not a decimal string as it came", () => {
    expect(formatDecimal("en", "1e3")).toBe("1e3");
  });
});

describe("times", () => {
  it("adds the duration to the start time on a 24-hour clock", () => {
    expect(endTime("08:00", 240)).toBe("12:00");
    expect(endTime("22:30", 120)).toBe("00:30");
  });

  it("counts down to a deadline and stops once it passed", () => {
    expect(remaining(new Date(NOW + 5.5 * 3600_000).toISOString(), NOW)).toEqual({ hours: 5, minutes: 30 });
    expect(remaining(new Date(NOW - 1).toISOString(), NOW)).toBeNull();
  });

  it("lists weekdays in week order", () => {
    expect(weekdaysText("en", ["FRIDAY", "MONDAY", "WEDNESDAY"])).toBe("Mon, Wed, & Fri");
  });

  it("describes a weekly schedule and a one-time visit", () => {
    expect(scheduleText("en", sentVersion.schedule, DEFAULT_DISPLAY)).toEqual({ when: "Every week on Mon, Wed, & Fri, from Mon, Jan 11", time: "8:00 AM – 12:00 PM" });
    expect(scheduleText("en", { ...sentVersion.schedule, intervalWeeks: 2 } as typeof sentVersion.schedule, DEFAULT_DISPLAY).when).toMatch(/^Every other week/);
    expect(scheduleText("en", { type: "ONE_TIME", date: "2027-01-12", startTime: "08:00", durationMinutes: 90 }, DEFAULT_DISPLAY)).toEqual({ when: "Tue, Jan 12", time: "8:00 AM – 9:30 AM" });
  });
});

describe("what a request allows", () => {
  it("withdraws only from the statuses booking.yaml lists", () => {
    expect(["DRAFT", "SUBMITTED", "UNDER_REVIEW", "CLARIFICATION_REQUIRED", "OFFERED", "EXPIRED"].every((status) => canWithdraw(status as never))).toBe(true);
    expect(["ACCEPTED", "WITHDRAWN", "DECLINED", "SHORTLISTING", "MEET_AND_GREET"].some((status) => canWithdraw(status as never))).toBe(false);
  });

  it("answers a clarification only while one is asked", () => {
    expect(canRespond(requestClarification)).toBe(true);
    expect(canRespond(requestUnderReview)).toBe(false);
  });

  it("shows the quote SLA only while the offer is being prepared", () => {
    expect(showsOfferDue(requestUnderReview)).toBe(true);
    expect(showsOfferDue({ ...requestUnderReview, status: "OFFERED" })).toBe(false);
  });

  it("places the request on the four steps of the design", () => {
    expect(requestSteps("UNDER_REVIEW")).toEqual({ submitted: "done", review: "current", offer: "upcoming", accept: "upcoming" });
    expect(requestSteps("OFFERED")).toEqual({ submitted: "done", review: "done", offer: "done", accept: "current" });
    expect(requestSteps("WITHDRAWN")).toBeNull();
  });
});

describe("which offer version can be accepted", () => {
  it("is the acceptable version while it is SENT and not past its expiry", () => {
    expect(acceptableVersionOf(offer, NOW)?.version).toBe(2);
    expect(acceptableVersionOf(offer, Date.parse(sentVersion.expiresAt))).toBeNull();
    const withoutAcceptable = structuredClone(offer);
    delete withoutAcceptable.acceptableVersion;
    expect(acceptableVersionOf(withoutAcceptable, NOW)).toBeNull();
  });

  it("shows the newest version when none can be accepted", () => {
    expect(shownVersionOf(offer, Date.parse(sentVersion.expiresAt) + 1).version).toBe(2);
  });
});

describe("action results", () => {
  it("tells a refused acceptance from a racing change, an unavailable market and a lost answer", () => {
    expect(bookingErrorOf(problem(409, BOOKING_PROBLEMS.stateConflict))).toBe("stateChanged");
    expect(bookingErrorOf(problem(409, PROBLEM_TYPES.concurrentChange))).toBe("concurrentChange");
    expect(bookingErrorOf(problem(503, BOOKING_PROBLEMS.unavailable))).toBe("unavailable");
    expect(bookingErrorOf(problem(null, null, { mayHaveTakenEffect: true }))).toBe("unknownOutcome");
    expect(bookingErrorOf(problem(null))).toBe("generic");
    expect(bookingErrorOf(problem(401))).toBe("sessionEnded");
    expect(bookingErrorOf(problem(404))).toBe("notFound");
  });

  it("never says nothing changed after a server error: any 5xx but booking-unavailable may have taken effect", () => {
    for (const status of [500, 502, 503, 504]) expect(bookingErrorOf(problem(status))).toBe("unknownOutcome");
    expect(bookingErrorOf(problem(503, BOOKING_PROBLEMS.unavailable))).toBe("unavailable");
    // Not reached at all: nothing was sent.
    expect(bookingErrorOf(problem(null))).toBe("generic");
  });

  it("counts length in code points, as the contract does, so characters outside the BMP count once", () => {
    // Each emoji is two UTF-16 units and one code point.
    expect(readText("😀".repeat(5), 5, true)).toEqual({ ok: true, value: "😀".repeat(5) });
    expect(readText("😀".repeat(6), 5, true)).toEqual({ ok: false, problem: "tooLong" });
  });

  it("reads free text: trimmed, within the limit in characters, never a NUL", () => {
    expect(readText("  Example  ", 10, true)).toEqual({ ok: true, value: "Example" });
    expect(readText("", 10, false)).toEqual({ ok: true, value: null });
    expect(readText(" ", 10, true)).toEqual({ ok: false, problem: "required" });
    expect(readText("ጽዳት".repeat(3), 9, true)).toEqual({ ok: true, value: "ጽዳት".repeat(3) });
    expect(readText("a".repeat(11), 10, true)).toEqual({ ok: false, problem: "tooLong" });
    expect(readText("Example\u0000", 10, true)).toEqual({ ok: false, problem: "invalid" });
  });

  it("reads only the page statuses and whole numbers it knows", () => {
    expect(requestPageStatus("withdrawn")).toBe("withdrawn");
    expect(requestPageStatus("<script>")).toBeNull();
    expect(wholeNumberOf("3", 0)).toBe(3);
    expect(wholeNumberOf("0", 1)).toBeNull();
    expect(wholeNumberOf("1.5", 0)).toBeNull();
  });
});
