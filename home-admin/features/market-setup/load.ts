import type {
  AdminMarket,
  ApiResult,
  City,
  CoverageZone,
  Currency,
  GoLiveRequest,
  GoLiveRequestList,
  IntegrationAdapter,
  Language,
  MarketPack,
  MarketSettings,
  MarketSetupApi,
  MarketStatus,
  SettingsSection,
  SettingsVersion,
  SettingsVersionSummary,
  SubCity,
  TranslationStatus,
} from "./api";

/*
 * The data of each page, loaded in parallel where the calls do not depend on each other. A page
 * shows its error state for the first call that failed, with that call's status and correlation ID.
 */

export interface LoadFailure {
  readonly kind: "failed";
  readonly status: number | null;
  readonly correlationId: string | null;
}

type Failed = Extract<ApiResult<unknown>, { ok: false }>;

const failure = (result: Failed): LoadFailure => ({ kind: "failed", status: result.problem.status, correlationId: result.correlationId });

function firstFailure(...results: readonly ApiResult<unknown>[]): LoadFailure | null {
  const failed = results.find((result): result is Failed => !result.ok);
  return failed === undefined ? null : failure(failed);
}

// --- Market list ---------------------------------------------------------------------------------

export type MarketListState =
  | LoadFailure
  | {
      readonly kind: "loaded";
      readonly markets: readonly AdminMarket[];
      /** Pending go-live requests the caller sees (every market's for the owner account). */
      readonly requests: readonly GoLiveRequest[];
      /** The platform reference data for the new-market dialog; null without markets.create-markets. */
      readonly reference: { readonly currencies: readonly Currency[]; readonly languages: readonly Language[] } | null;
    };

/** The most pages of go-live requests the market list reads; the rest would wait for paging. */
export const GO_LIVE_REQUEST_PAGES = 20;

/** Every page of the go-live requests, following `nextCursor` (at most GO_LIVE_REQUEST_PAGES). */
export async function allGoLiveRequests(api: MarketSetupApi, query: { status?: GoLiveRequest["status"] }): Promise<ApiResult<GoLiveRequestList>> {
  const first = await api.listGoLiveRequests(query);
  if (!first.ok) return first;
  const items = [...first.data.items];
  let cursor = first.data.nextCursor;
  for (let page = 1; cursor !== undefined && page < GO_LIVE_REQUEST_PAGES; page += 1) {
    const next = await api.listGoLiveRequests({ ...query, cursor });
    if (!next.ok) return next;
    items.push(...next.data.items);
    cursor = next.data.nextCursor;
  }
  return { ok: true, data: { items }, correlationId: first.correlationId };
}

export async function loadMarketList(api: MarketSetupApi, status: MarketStatus | undefined, canCreate: boolean): Promise<MarketListState> {
  const [markets, requests, currencies, languages] = await Promise.all([
    api.listMarkets(status),
    allGoLiveRequests(api, { status: "PENDING" }),
    canCreate ? api.listCurrencies() : null,
    canCreate ? api.listLanguages() : null,
  ]);
  const failed = firstFailure(markets, requests);
  if (failed !== null || !markets.ok || !requests.ok) return failed ?? { kind: "failed", status: null, correlationId: null };
  // The dialog's reference data is optional: without it the dialog says it cannot be opened.
  const reference = currencies?.ok === true && languages?.ok === true ? { currencies: currencies.data.items, languages: languages.data.items } : null;
  return { kind: "loaded", markets: markets.data.items, requests: requests.data.items, reference };
}

// --- One market ----------------------------------------------------------------------------------

export type MarketPackState = LoadFailure | { readonly kind: "loaded"; readonly market: AdminMarket; readonly pack: MarketPack };

/** The market and its Market Pack, evaluated now (getAdminMarketPack). */
export async function loadMarketPack(api: MarketSetupApi, code: string): Promise<MarketPackState> {
  const [market, pack] = await Promise.all([api.getMarket(code), api.getPack(code)]);
  if (!market.ok) return failure(market);
  if (!pack.ok) return failure(pack);
  return { kind: "loaded", market: market.data, pack: pack.data };
}

export type GoLiveState =
  | LoadFailure
  | {
      readonly kind: "loaded";
      readonly market: AdminMarket;
      readonly pack: MarketPack;
      /** The PENDING request, if the market has one (`pendingGoLiveRequestId`). */
      readonly request: GoLiveRequest | null;
    };

/**
 * The go-live review: the market, its Market Pack evaluated now (whose fingerprint an approval
 * sends back) and the pending request with the fingerprint it recorded.
 */
export async function loadGoLive(api: MarketSetupApi, code: string): Promise<GoLiveState> {
  const loaded = await loadMarketPack(api, code);
  if (loaded.kind !== "loaded") return loaded;
  const pendingId = loaded.market.pendingGoLiveRequestId;
  if (pendingId === undefined) return { ...loaded, request: null };
  const request = await api.getGoLiveRequest(code, pendingId);
  if (!request.ok) return failure(request);
  return { ...loaded, request: request.data };
}

export type SettingsState = LoadFailure | { readonly kind: "loaded"; readonly market: AdminMarket; readonly settings: MarketSettings };

export async function loadSettings(api: MarketSetupApi, code: string): Promise<SettingsState> {
  const [market, settings] = await Promise.all([api.getMarket(code), api.getSettings(code)]);
  if (!market.ok) return failure(market);
  if (!settings.ok) return failure(settings);
  return { kind: "loaded", market: market.data, settings: settings.data };
}

export type SectionState =
  | LoadFailure
  | { readonly kind: "notFound" }
  | {
      readonly kind: "loaded";
      readonly market: AdminMarket;
      readonly section: SettingsSection;
      readonly versions: readonly SettingsVersionSummary[];
      /** The content of the version in effect, the starting point of a new draft; null if none. */
      readonly inEffect: SettingsVersion | null;
    };

export async function loadSection(api: MarketSetupApi, code: string, sectionCode: string): Promise<SectionState> {
  const loaded = await loadSettings(api, code);
  if (loaded.kind !== "loaded") return loaded;
  const section = loaded.settings.sections.find((candidate) => candidate.section === sectionCode);
  if (section === undefined) return { kind: "notFound" };
  const [versions, inEffect] = await Promise.all([
    api.listVersions(code, sectionCode),
    section.inEffect === undefined ? null : api.getVersion(code, sectionCode, section.inEffect.versionId),
  ]);
  if (!versions.ok) return failure(versions);
  if (inEffect !== null && !inEffect.ok) return failure(inEffect);
  return { kind: "loaded", market: loaded.market, section, versions: versions.data.items, inEffect: inEffect?.data ?? null };
}

export type VersionState =
  | LoadFailure
  | { readonly kind: "notFound" }
  | { readonly kind: "loaded"; readonly market: AdminMarket; readonly section: SettingsSection; readonly version: SettingsVersion };

export async function loadVersion(api: MarketSetupApi, code: string, sectionCode: string, versionId: string): Promise<VersionState> {
  const [loaded, version] = await Promise.all([loadSettings(api, code), api.getVersion(code, sectionCode, versionId)]);
  if (loaded.kind !== "loaded") return loaded;
  const section = loaded.settings.sections.find((candidate) => candidate.section === sectionCode);
  if (section === undefined) return { kind: "notFound" };
  if (!version.ok) return failure(version);
  return { kind: "loaded", market: loaded.market, section, version: version.data };
}

/** The sections the payments screen reads: payment methods and routing, payout channels, messaging senders. */
export const ROUTING_SECTIONS = ["payments", "payouts", "messaging"] as const;
export type RoutingSection = (typeof ROUTING_SECTIONS)[number];

export interface RoutingSectionState {
  readonly section: SettingsSection | null;
  /** The version in effect, with its content and references. */
  readonly inEffect: SettingsVersion | null;
  /** The open version (a draft, or one awaiting approval), with its content and references. */
  readonly open: SettingsVersion | null;
}

export type PaymentsState =
  | LoadFailure
  | {
      readonly kind: "loaded";
      readonly market: AdminMarket;
      readonly sections: Readonly<Record<RoutingSection, RoutingSectionState>>;
      readonly adapters: readonly IntegrationAdapter[];
    };

export async function loadPayments(api: MarketSetupApi, code: string): Promise<PaymentsState> {
  const [loaded, adapters] = await Promise.all([loadSettings(api, code), api.listAdapters(code)]);
  if (loaded.kind !== "loaded") return loaded;
  if (!adapters.ok) return failure(adapters);
  const entries = await Promise.all(
    ROUTING_SECTIONS.map(async (name): Promise<[RoutingSection, RoutingSectionState] | LoadFailure> => {
      const section = loaded.settings.sections.find((candidate) => candidate.section === name) ?? null;
      const [inEffect, open] = await Promise.all([
        section?.inEffect === undefined ? null : api.getVersion(code, name, section.inEffect.versionId),
        section?.open === undefined ? null : api.getVersion(code, name, section.open.versionId),
      ]);
      if (inEffect !== null && !inEffect.ok) return failure(inEffect);
      if (open !== null && !open.ok) return failure(open);
      return [name, { section, inEffect: inEffect?.data ?? null, open: open?.data ?? null }];
    }),
  );
  const failed = entries.find((entry): entry is LoadFailure => !Array.isArray(entry));
  if (failed !== undefined) return failed;
  const sections = Object.fromEntries(entries as [RoutingSection, RoutingSectionState][]) as Record<RoutingSection, RoutingSectionState>;
  return { kind: "loaded", market: loaded.market, sections, adapters: adapters.data.items };
}

export type ZonesState =
  | LoadFailure
  | {
      readonly kind: "loaded";
      readonly market: AdminMarket;
      readonly cities: readonly City[];
      readonly subCities: Readonly<Record<string, readonly SubCity[]>>;
      readonly zones: readonly CoverageZone[];
    };

/** Cities with their sub-cities, and every coverage zone with its boundary for the map. */
export async function loadZones(api: MarketSetupApi, code: string): Promise<ZonesState> {
  const [market, cities, zones] = await Promise.all([api.getMarket(code), api.listCities(code), api.listZones(code)]);
  const failed = firstFailure(market, cities, zones);
  if (failed !== null || !market.ok || !cities.ok || !zones.ok) return failed ?? { kind: "failed", status: null, correlationId: null };
  const lists = await Promise.all(cities.data.items.map((city) => api.listSubCities(code, city.id)));
  const listFailure = firstFailure(...lists);
  if (listFailure !== null) return listFailure;
  const subCities = Object.fromEntries(cities.data.items.map((city, index) => [city.id, lists[index]?.ok === true ? lists[index].data.items : []]));
  return { kind: "loaded", market: market.data, cities: cities.data.items, subCities, zones: zones.data.items };
}

export type TranslationsState = LoadFailure | { readonly kind: "loaded"; readonly market: AdminMarket; readonly status: TranslationStatus };

export async function loadTranslations(api: MarketSetupApi, code: string): Promise<TranslationsState> {
  const [market, status] = await Promise.all([api.getMarket(code), api.getTranslationStatus(code)]);
  if (!market.ok) return failure(market);
  if (!status.ok) return failure(status);
  return { kind: "loaded", market: market.data, status: status.data };
}
