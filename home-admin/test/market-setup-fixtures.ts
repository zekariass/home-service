import type { AdminMarket, GoLiveRequest, MarketPack, MarketPackItem, SettingsSection, SettingsVersion } from "@/features/market-setup/api";

/*
 * Fixtures of the market set-up screens: the contract's illustrative market XA (markets.yaml
 * examples), the test currency XTS, the zone Etc/GMT-3, made-up IDs, secret names and references.
 * No real market, person or credential.
 */

export const CODE = "XA";
export const OWNER_ID = "01a2d5a0-0000-7000-8000-00000000f0a1";
export const SUPER_ADMIN_ID = "01a2d5a0-0000-7000-8000-00000000f0b2";
export const REQUEST_ID = "01a2d5a0-0000-7000-8000-00000000c001";
export const VERSION_ID = "01a2d5a0-0000-7000-8000-00000000d001";
export const ZONE_ID = "01a2d5a0-0000-7000-8000-00000000e001";
export const CITY_ID = "01a2d5a0-0000-7000-8000-00000000e101";
export const FINGERPRINT_NOW = "a".repeat(64);
export const FINGERPRINT_REQUESTED = "b".repeat(64);
export const KEY = "5f0d7e2a-1b3c-4d5e-8f90-a1b2c3d4e5f6";

export const market = (overrides: Partial<AdminMarket> = {}): AdminMarket => ({
  id: "01a2d5a0-0000-7000-8000-00000000a001",
  code: CODE,
  name: "Example market (illustrative)",
  status: "DRAFT",
  defaultCurrency: "XTS",
  languages: ["en"],
  defaultLanguage: "en",
  timeZone: "Etc/GMT-3",
  createdAt: "2027-01-05T08:00:00Z",
  ...overrides,
});

export const passed = (code: MarketPackItem["code"], packSection: number): MarketPackItem => ({
  code,
  packSection,
  kind: "AUTOMATIC",
  status: "PASSED",
  notApplicableAllowed: false,
  failures: [],
});

export const zonesFailed: MarketPackItem = {
  code: "COVERAGE_ZONES",
  packSection: 5,
  kind: "AUTOMATIC",
  status: "FAILED",
  notApplicableAllowed: false,
  failures: [{ code: "no_active_zone" }],
};

export const legalMissing: MarketPackItem = {
  code: "LEGAL_ENTITY",
  packSection: 1,
  kind: "EVIDENCE",
  status: "MISSING",
  notApplicableAllowed: false,
  failures: [],
};

export const pack = (overrides: Partial<MarketPack> = {}): MarketPack => ({
  marketCode: CODE,
  marketStatus: "DRAFT",
  complete: true,
  evaluatedAt: "2027-01-20T10:00:00Z",
  fingerprint: FINGERPRINT_NOW,
  items: [passed("CURRENCY_AND_ROUNDING", 2), passed("COVERAGE_ZONES", 5)],
  ...overrides,
});

export const incompletePack = () => pack({ complete: false, items: [passed("CURRENCY_AND_ROUNDING", 2), zonesFailed, legalMissing] });

export const request = (overrides: Partial<GoLiveRequest> = {}): GoLiveRequest => ({
  id: REQUEST_ID,
  marketCode: CODE,
  status: "PENDING",
  lockVersion: 0,
  requestedBy: SUPER_ADMIN_ID,
  requestedAt: "2027-01-21T09:00:00Z",
  packFingerprint: FINGERPRINT_NOW,
  callerCanDecide: false,
  ...overrides,
});

export const paymentsSection: SettingsSection = {
  section: "payments",
  ownerModule: "markets",
  requiredForGoLive: true,
  approvalRequired: true,
  scheduled: [],
};

/** A payments version whose gateway credentials carry a property a SecretReference must not have. */
export const paymentsVersion = (): SettingsVersion =>
  ({
    version: 1,
    versionId: VERSION_ID,
    section: "payments",
    ref: "XA-payments-v1",
    status: "DRAFT",
    lockVersion: 3,
    inEffect: false,
    contentHash: "c".repeat(64),
    createdAt: "2027-01-10T08:00:00Z",
    updatedAt: "2027-01-10T08:00:00Z",
    content: {
      section: "payments",
      feeTreatment: "ABSORBED",
      gateways: [
        {
          code: "fake-gateway",
          adapter: "fake",
          enabled: true,
          credentials: { secretName: "markets/xa/payments/fake/api-key", value: "ROGUE-SECRET-VALUE-0000" },
          webhookSigningSecret: { secretName: "markets/xa/payments/fake/webhook-signing", token: "ROGUE-TOKEN-1111" },
        },
      ],
      methods: [
        {
          code: "fake-wallet",
          enabled: true,
          group: "MOBILE_MONEY",
          names: [{ language: "en", text: "Fake wallet", needsReview: false }],
          customerAction: "APPROVE_ON_PHONE",
          requiresPhoneNumber: true,
          routes: [{ gateway: "fake-gateway" }],
        },
      ],
    },
    references: [
      { pointer: "/gateways/0/credentials", kind: "SECRET", name: "markets/xa/payments/fake/api-key", available: true },
      { pointer: "/gateways/0/webhookSigningSecret", kind: "SECRET", name: "markets/xa/payments/fake/webhook-signing", available: false },
    ],
  }) as unknown as SettingsVersion;
