import type {
  AdminService,
  AdminServiceSummary,
  ApiResult,
  CatalogueApi,
  FormVersion,
  FormVersionSummary,
  PriceBookVersion,
  PriceBookVersionSummary,
  PriceTestRun,
} from "./api";

/*
 * The data of each page, loaded through the feature's client and handed to the views as a state:
 * loaded, or failed with the API's correlation ID (the States page's error state). The page
 * components do the request-time work; these functions only call the API, so the tests run them
 * with a fake `fetch`.
 */

export type Failure = { readonly kind: "failed"; readonly status: number | null; readonly correlationId: string | null };

function failure(result: Extract<ApiResult<unknown>, { ok: false }>): Failure {
  return { kind: "failed", status: result.problem.status, correlationId: result.correlationId };
}

export type ServicesState = Failure | { readonly kind: "loaded"; readonly services: readonly AdminServiceSummary[] };

export async function loadServices(api: CatalogueApi): Promise<ServicesState> {
  const result = await api.listServices();
  return result.ok ? { kind: "loaded", services: result.data.items } : failure(result);
}

export type ServiceState =
  | Failure
  | {
      readonly kind: "loaded";
      readonly service: AdminService;
      readonly formVersions: readonly FormVersionSummary[] | Failure;
      /** Null when the staff member may not see price books (pricing.view-price-books). */
      readonly priceBookVersions: readonly PriceBookVersionSummary[] | Failure | null;
    };

/** A service with its form versions and, if the staff member may see them, its price book versions. */
export async function loadService(api: CatalogueApi, serviceCode: string, viewPriceBooks: boolean): Promise<ServiceState> {
  const [service, forms, books] = await Promise.all([
    api.getService(serviceCode),
    api.listFormVersions(serviceCode),
    viewPriceBooks ? api.listPriceBookVersions(serviceCode) : Promise.resolve(null),
  ]);
  if (!service.ok) return failure(service);
  return {
    kind: "loaded",
    service: service.data,
    formVersions: forms.ok ? forms.data.items : failure(forms),
    priceBookVersions: books === null ? null : books.ok ? books.data.items : failure(books),
  };
}

export type PriceBookVersionState =
  | Failure
  | {
      readonly kind: "loaded";
      readonly service: AdminService;
      readonly version: PriceBookVersion;
      readonly versions: readonly PriceBookVersionSummary[];
      /** The test run of the version, run for this page (it changes nothing), or why it failed. */
      readonly run: PriceTestRun | Failure | null;
      /** The version to compare with: the superseded one for a review, else the one in effect. */
      readonly compareWith: PriceBookVersion | null;
    };

/**
 * One price book version with what its page shows: the service (names, variants), every version
 * (for the chips and the comparison), the test run (for drafts, versions awaiting approval and
 * reviews: `withRun`) and the version to compare with: the one the run says it supersedes, or the
 * version in effect when there is no run.
 */
export async function loadPriceBookVersion(api: CatalogueApi, serviceCode: string, versionId: string, withRun: boolean): Promise<PriceBookVersionState> {
  const [service, version, versions] = await Promise.all([
    api.getService(serviceCode),
    api.getPriceBookVersion(serviceCode, versionId),
    api.listPriceBookVersions(serviceCode),
  ]);
  if (!service.ok) return failure(service);
  if (!version.ok) return failure(version);
  if (!versions.ok) return failure(versions);
  const runResult = withRun ? await api.runPriceTestCases(serviceCode, versionId) : null;
  const run = runResult === null ? null : runResult.ok ? runResult.data : failure(runResult);
  const supersededNumber = run !== null && !("kind" in run) ? run.supersedes?.version : undefined;
  const target =
    supersededNumber !== undefined
      ? versions.data.items.find((item) => item.version === supersededNumber)
      : versions.data.items.find((item) => item.inEffect && item.versionId !== versionId);
  let compareWith: PriceBookVersion | null = null;
  if (target !== undefined && target.versionId !== versionId) {
    const other = await api.getPriceBookVersion(serviceCode, target.versionId);
    compareWith = other.ok && other.data.version !== version.data.version ? other.data : null;
  }
  return { kind: "loaded", service: service.data, version: version.data, versions: versions.data.items, run, compareWith };
}

export type NewPriceBookState =
  | Failure
  | {
      readonly kind: "loaded";
      readonly service: AdminService;
      readonly versions: readonly PriceBookVersionSummary[];
      /** The version the new draft starts from: the one in effect, else the latest published. */
      readonly startFrom: PriceBookVersion | null;
    };

export async function loadNewPriceBook(api: CatalogueApi, serviceCode: string): Promise<NewPriceBookState> {
  const [service, versions] = await Promise.all([api.getService(serviceCode), api.listPriceBookVersions(serviceCode)]);
  if (!service.ok) return failure(service);
  if (!versions.ok) return failure(versions);
  const published = versions.data.items.filter((item) => item.status === "PUBLISHED");
  const base = published.find((item) => item.inEffect) ?? published[published.length - 1];
  let startFrom: PriceBookVersion | null = null;
  if (base !== undefined) {
    const read = await api.getPriceBookVersion(serviceCode, base.versionId);
    if (!read.ok) return failure(read);
    startFrom = read.data;
  }
  return { kind: "loaded", service: service.data, versions: versions.data.items, startFrom };
}

export type FormVersionState =
  | Failure
  | { readonly kind: "loaded"; readonly service: AdminService; readonly version: FormVersion | null; readonly versions: readonly FormVersionSummary[] };

/** A form version (or, for a new draft, the version in effect to start from) with its service. */
export async function loadFormVersion(api: CatalogueApi, serviceCode: string, versionId: string | null): Promise<FormVersionState> {
  const [service, versions] = await Promise.all([api.getService(serviceCode), api.listFormVersions(serviceCode)]);
  if (!service.ok) return failure(service);
  if (!versions.ok) return failure(versions);
  const id = versionId ?? service.data.formInEffect?.versionId ?? null;
  if (id === null) return { kind: "loaded", service: service.data, version: null, versions: versions.data.items };
  const version = await api.getFormVersion(serviceCode, id);
  if (!version.ok) return failure(version);
  return { kind: "loaded", service: service.data, version: version.data, versions: versions.data.items };
}
