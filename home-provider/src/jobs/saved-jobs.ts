// The provider's upcoming jobs, kept on the device so they stay readable offline (P1.K1, Design
// §16 "job details cached in the provider app"; assignment.yaml MyJob and MyJobDetails).
//
// What is kept, and only that (data minimisation, Design §13.1):
// - Only ACCEPTED upcoming jobs: what listMyJobs, getMyJob and an acceptance answer return.
//   Offers are never kept (they are answered online, and they hold pay and a distance).
// - Of the released details only the service address's free-text values (house number,
//   landmark: what the job screen shows), the customer's first name and the customer's notes
//   (access hints such as "the green gate", phone-like text already masked by the server). Not
//   the map pin (neither `details.location` nor the address's LOCATION value), not the city and
//   sub-city IDs (the area names them), not the team's names: no K1 screen needs them offline.
//
// Where: the offline cache, encrypted at rest and sealed with the signed-in account
// (`personal: true`, offline-cache.ts), so it never decrypts for another account; sign-out's
// wipe deletes it with the key.
//
// How long: each job until the earlier of the server's `offlineRetainUntil` (the visit's end
// plus `jobDetailsRetainAfterVisitHours`, assignment.yaml Q8) and the app's own cap after the
// visit's end, below. An expired job is never shown, and is deleted the next time the list is
// read or written. A job the server no longer lists (skipped, rescheduled, cancelled, released)
// is deleted when the list is refreshed, and a job getMyJob answers with 404 is deleted at once.
import type { CachedResource, OfflineCache } from '@/cache/offline-cache';

import type { MyJob } from './jobs-api';

/**
 * OPEN-QUESTION: https://github.com/zekariass/home-service/pull/80 (assignment.yaml Q8, Design §13.1): how long the
 * app may keep a job's details after the visit ends. ILLUSTRATIVE: 2 hours, the same value as
 * the contract's illustrative `jobDetailsRetainAfterVisitHours`. The server's
 * `offlineRetainUntil` applies when it is earlier; this cap only stops a wrong or missing server
 * value from keeping personal data longer.
 */
export const RETAIN_AFTER_JOB_MS_ILLUSTRATIVE = 2 * 60 * 60 * 1000;

/**
 * How long the saved list may be shown without a refresh: the server's listing window (14 days)
 * plus a day. An engineering bound behind the per-job expiry, not a product rule.
 */
const SAVED_LIST_MAX_AGE_MS = 15 * 24 * 60 * 60 * 1000;

/** What the job screens show of one job's released details. */
export interface SavedJobDetails {
  readonly serviceAddress: { readonly values: Readonly<Record<string, string>> };
  readonly customerFirstName: string;
  readonly customerNotes?: string;
}

/** One accepted job as kept on the device: MyJob without the map pin, the IDs, the team and the actions. */
export interface SavedJob {
  readonly assignmentId: string;
  readonly role: MyJob['role'];
  readonly occurrenceStatus: MyJob['occurrenceStatus'];
  readonly serviceCode: string;
  readonly variantCode: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly timeZone: string;
  readonly area: Pick<MyJob['area'], 'name' | 'names'>;
  readonly pay: MyJob['pay'];
  readonly detailsStatus: MyJob['detailsStatus'];
  readonly detailsAvailableFrom: string;
  readonly offlineRetainUntil: string;
  readonly details?: SavedJobDetails;
}

export interface SavedJobs {
  /** When the server last answered the list (ISO 8601): "saved N min ago". */
  readonly fetchedAt: string;
  readonly jobs: readonly SavedJob[];
}

const isString = (value: unknown): value is string => typeof value === 'string';

function isSavedJob(value: unknown): value is SavedJob {
  const job = value as SavedJob | null;
  return (
    typeof job === 'object' &&
    job !== null &&
    [job.assignmentId, job.startsAt, job.endsAt, job.timeZone, job.serviceCode, job.offlineRetainUntil].every(isString) &&
    typeof job.pay?.total?.amount === 'string' &&
    typeof job.area?.name === 'string'
  );
}

function isSavedJobs(value: unknown): value is SavedJobs {
  const saved = value as SavedJobs | null;
  return typeof saved === 'object' && saved !== null && isString(saved.fetchedAt) && Array.isArray(saved.jobs) && saved.jobs.every(isSavedJob);
}

export const savedJobsResource: CachedResource<SavedJobs> = {
  name: 'providerJobs',
  version: 1,
  maxAgeMs: SAVED_LIST_MAX_AGE_MS,
  personal: true,
  parse: (value) => (isSavedJobs(value) ? value : undefined),
};

export const SAVED_JOBS_KEY = 'upcoming';

/** The address keys that are never free text (markets.yaml AddressField: LOCATION, CITY, SUB_CITY in Ethiopia's schema). */
const NOT_TEXT_KEYS = new Set(['location', 'city', 'sub_city']);
/** `latitude,longitude` (a LOCATION value), whatever its key. */
const COORDINATES = /^\s*-?\d+(\.\d+)?\s*,\s*-?\d+(\.\d+)?\s*$/;
/** An ID (a CITY or SUB_CITY value), whatever its key. */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Only the address's free-text values: the map pin and the city and sub-city IDs are dropped by
 * key and, for a market whose keys differ, by their shape (markets.yaml: a LOCATION value is
 * `latitude,longitude`, CITY and SUB_CITY values are IDs). Empty values are dropped too.
 */
export function addressTextValues(values: Readonly<Record<string, string>>): Record<string, string> {
  return Object.fromEntries(
    Object.entries(values).filter(
      ([key, value]) => !NOT_TEXT_KEYS.has(key) && value.trim() !== '' && !COORDINATES.test(value) && !UUID.test(value.trim()),
    ),
  );
}

/** The minimum of a MyJob the app keeps (see the file comment). */
export function toSavedJob(job: MyJob): SavedJob {
  const details = job.detailsStatus === 'RELEASED' ? job.details : undefined;
  return {
    assignmentId: job.assignmentId,
    role: job.role,
    occurrenceStatus: job.occurrenceStatus,
    serviceCode: job.serviceCode,
    variantCode: job.variantCode,
    startsAt: job.startsAt,
    endsAt: job.endsAt,
    timeZone: job.timeZone,
    area: { name: job.area.name, names: job.area.names },
    pay: job.pay,
    detailsStatus: job.detailsStatus,
    detailsAvailableFrom: job.detailsAvailableFrom,
    offlineRetainUntil: job.offlineRetainUntil,
    ...(details === undefined
      ? {}
      : {
          details: {
            serviceAddress: { values: addressTextValues(details.serviceAddress.values) },
            customerFirstName: details.customerFirstName,
            ...(details.customerNotes === undefined ? {} : { customerNotes: details.customerNotes }),
          },
        }),
  };
}

/** When the app deletes this job: the earlier of the server's `offlineRetainUntil` and the app's cap. */
export function keepUntil(job: Pick<SavedJob, 'offlineRetainUntil' | 'endsAt'>): number {
  const server = Date.parse(job.offlineRetainUntil);
  const cap = Date.parse(job.endsAt) + RETAIN_AFTER_JOB_MS_ILLUSTRATIVE;
  // An unreadable time keeps nothing.
  return Number.isNaN(server) || Number.isNaN(cap) ? Number.NEGATIVE_INFINITY : Math.min(server, cap);
}

/** The jobs still kept at `now`, earliest first. */
export function currentJobs(jobs: readonly SavedJob[], now: Date): SavedJob[] {
  return jobs
    .filter((job) => keepUntil(job) > now.getTime())
    .sort((a, b) => Date.parse(a.startsAt) - Date.parse(b.startsAt));
}

/**
 * Reads and changes the saved list, one operation at a time (a list refresh and a job screen's
 * refresh must not overwrite each other). Writes take the cache epoch read before the request,
 * so an answer that arrives after sign-out is never saved for the next session.
 */
export class SavedJobsStore {
  private queue: Promise<unknown> = Promise.resolve();

  constructor(
    private readonly cache: OfflineCache,
    private readonly now: () => Date,
  ) {}

  /** The saved jobs, without the expired ones, which are deleted. Null when nothing is saved. */
  read(): Promise<SavedJobs | null> {
    return this.serial(async () => this.prune(await this.load()));
  }

  /** Replaces the list with the server's answer: jobs it no longer lists are deleted. */
  replace(jobs: readonly MyJob[], epoch: number): Promise<SavedJobs | null> {
    return this.serial(() => this.save({ fetchedAt: this.now().toISOString(), jobs: jobs.map(toSavedJob) }, epoch));
  }

  /** Saves one job's fresh state (after accepting it, or from getMyJob). */
  upsert(job: MyJob, epoch: number): Promise<SavedJobs | null> {
    return this.serial(async () => {
      const saved = await this.load();
      const others = (saved?.jobs ?? []).filter((item) => item.assignmentId !== job.assignmentId);
      return this.save({ fetchedAt: saved?.fetchedAt ?? this.now().toISOString(), jobs: [...others, toSavedJob(job)] }, epoch);
    });
  }

  /** Deletes one job: the server answered 404 (released, or not this provider's). */
  remove(assignmentId: string): Promise<SavedJobs | null> {
    return this.serial(async () => {
      const saved = await this.load();
      if (saved === null) {
        return null;
      }
      return this.save({ ...saved, jobs: saved.jobs.filter((job) => job.assignmentId !== assignmentId) }, this.cache.epoch);
    });
  }

  private async load(): Promise<SavedJobs | null> {
    try {
      return (await this.cache.read(savedJobsResource, SAVED_JOBS_KEY))?.value ?? null;
    } catch {
      return null;
    }
  }

  /** Deletes the expired jobs from storage too, not only from the screen. */
  private async prune(saved: SavedJobs | null): Promise<SavedJobs | null> {
    if (saved === null) {
      return null;
    }
    const kept = currentJobs(saved.jobs, this.now());
    if (kept.length === saved.jobs.length) {
      return { ...saved, jobs: kept };
    }
    return this.save({ ...saved, jobs: kept }, this.cache.epoch);
  }

  private async save(saved: SavedJobs, epoch: number): Promise<SavedJobs | null> {
    const kept: SavedJobs = { ...saved, jobs: currentJobs(saved.jobs, this.now()) };
    if (epoch !== this.cache.epoch) {
      return null; // signed out meanwhile: the answer belongs to the ended session
    }
    try {
      if (kept.jobs.length === 0) {
        await this.cache.remove(savedJobsResource, SAVED_JOBS_KEY);
      } else if (!(await this.cache.write(savedJobsResource, SAVED_JOBS_KEY, kept, { epoch }))) {
        return null; // signed out meanwhile: nothing of the ended session is kept or shown
      }
    } catch {
      // Not saved this time (storage failed); still shown.
    }
    return kept;
  }

  private serial<T>(operation: () => Promise<T>): Promise<T> {
    const run = this.queue.then(operation, operation);
    this.queue = run.catch(() => undefined);
    return run;
  }
}
