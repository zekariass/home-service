import "server-only";

import type { Locale } from "@home-service/i18n/website";
import { cacheLife } from "next/cache";

import { getCatalogueService, listCatalogueServices, type CatalogueService, type ServiceSummary } from "@/lib/api/catalogue";
import { apiBaseUrl } from "@/lib/api/config";

/*
 * Service and variant names for the codes on requests, offers, orders and visits. The catalogue is
 * public reference data, the same for every visitor, so it is cached like the markets' (keyed by
 * the API address, the market and the code: no personal data). A failure is never cached.
 */

async function cachedServices(baseUrl: string, market: string): Promise<ServiceSummary[]> {
  "use cache";
  cacheLife("hours");
  const result = await listCatalogueServices({ baseUrl }, market);
  if (!result.ok) throw new Error("listCatalogueServices failed");
  return result.data.items;
}

async function cachedService(baseUrl: string, market: string, serviceCode: string): Promise<CatalogueService> {
  "use cache";
  cacheLife("hours");
  const result = await getCatalogueService({ baseUrl }, market, serviceCode);
  if (!result.ok) throw new Error("getCatalogueService failed");
  return result.data;
}

type Texts = readonly { readonly language: string; readonly name: string }[];

/** The name in the language, else in English, else null. */
export function catalogueName(texts: Texts, locale: Locale): string | null {
  return texts.find((text) => text.language === locale)?.name ?? texts.find((text) => text.language === "en")?.name ?? null;
}

/** Names service codes (and, given the services, variant codes) in one language. */
export interface CatalogueNames {
  service(code: string): string | null;
  variant(serviceCode: string, variantCode: string): string | null;
  /** Whether the service's sample prices are labelled illustrative (Design §5.2); false when unknown. */
  illustrative(code: string): boolean;
}

export function catalogueNames(locale: Locale, services: readonly ServiceSummary[], details: readonly CatalogueService[] = []): CatalogueNames {
  return {
    service: (code) => {
      const found = services.find((service) => service.code === code) ?? details.find((service) => service.code === code);
      return found === undefined ? null : catalogueName(found.texts, locale);
    },
    variant: (serviceCode, variantCode) => {
      const variant = details.find((service) => service.code === serviceCode)?.variants.find((candidate) => candidate.code === variantCode);
      return variant === undefined ? null : catalogueName(variant.texts, locale);
    },
    illustrative: (code) => (services.find((service) => service.code === code) ?? details.find((service) => service.code === code))?.illustrative === true,
  };
}

/**
 * The market's active services, and the full records of `detailCodes` (for their variant names).
 * Whatever cannot be loaded is left out: the pages then show the code itself.
 */
export async function loadCatalogueNames(locale: Locale, market: string, detailCodes: readonly string[] = []): Promise<CatalogueNames> {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return catalogueNames(locale, []);
  const [services, ...details] = await Promise.all([
    cachedServices(baseUrl, market).catch(() => [] as ServiceSummary[]),
    ...[...new Set(detailCodes)].map((code) => cachedService(baseUrl, market, code).catch(() => null)),
  ]);
  return catalogueNames(
    locale,
    services as ServiceSummary[],
    details.filter((detail): detail is CatalogueService => detail !== null),
  );
}
