import type { Schema } from "@home-service/api-client";

/*
 * The closed value lists of the contract (markets.yaml, customer.yaml CalendarDisplay) that the
 * market creation form offers. They are the contract's enum values, typed against the generated
 * schema so a contract change fails the typecheck; no value is chosen for the staff member (the
 * rounding mode, the currency display and the clock have no default, Q5).
 */

type CustomerRounding = Schema<"CustomerRounding">;
type MarketTimeOfDay = Schema<"MarketTimeOfDay">;

export const ROUNDING_MODES = ["UP", "DOWN", "HALF_UP", "HALF_EVEN"] as const satisfies readonly CustomerRounding["mode"][];
export const CURRENCY_DISPLAYS = ["CODE", "SYMBOL", "NARROW_SYMBOL"] as const satisfies readonly Schema<"CurrencyDisplay">[];
export const CALENDARS = ["GREGORIAN", "ETHIOPIAN"] as const satisfies readonly Schema<"CalendarDisplay">[];
export const TIME_CONVENTIONS = ["INTERNATIONAL", "ETHIOPIAN"] as const satisfies readonly MarketTimeOfDay["conventions"][number][];
export const CLOCKS = ["H12", "H24"] as const satisfies readonly MarketTimeOfDay["clock"][];
export const MARKET_STATUSES = ["DRAFT", "LIVE"] as const satisfies readonly Schema<"MarketStatus">[];

export const isOneOf = <T extends string>(list: readonly T[], value: unknown): value is T => typeof value === "string" && (list as readonly string[]).includes(value);
