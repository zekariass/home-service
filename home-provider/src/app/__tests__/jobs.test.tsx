// Job offers and jobs, with the app's real routes, the fake backend (src/test/fake-backend.ts:
// assignment.yaml's provider operations with Idempotency-Keys) and the memory services.
// P1.K1's "done when":
// - "A job offer can be accepted on a slow network": a lost answer is retried with the same
//   key, an answer the app could not confirm keeps its key for the next tap, and the offer is
//   accepted once; a 409 says what became of the offer.
// - "Job details stay readable offline": an accepted job's details are saved (encrypted, the
//   minimum) and shown without a network; expired, released and signed-out data is deleted.
import { act, fireEvent, renderRouter, screen, waitFor, within } from 'expo-router/testing-library';
import { AccessibilityInfo } from 'react-native';

import { SAVED_JOBS_KEY, savedJobsResource } from '@/jobs/saved-jobs';
import type { NetworkStatus } from '@/network/network-status';
import { FAKE_CODE, FakeBackend, fakeJobFor, fakeOffer } from '@/test/fake-backend';
import { createTestServices, type TestServices } from '@/test/test-services';

let mockServices: TestServices;
let mockNetwork: NetworkStatus = 'online';
let backend: FakeBackend;
/** The phone's clock, and the server's: they can differ. */
let phoneNow: Date;
let serverNow: Date;

jest.mock('@/services/device-services', () => ({ createDeviceServices: () => mockServices }));
jest.mock('@/network/network-status', () => ({ useNetworkStatus: () => mockNetwork }));

const OFFER_ID = '0194a1b2-3c00-7d00-8e00-000000000301';
const ACCEPT_PATH = `/api/v1/provider/job-offers/${OFFER_ID}/acceptance`;
const DECLINE_PATH = `/api/v1/provider/job-offers/${OFFER_ID}/decline`;

beforeAll(() => {
  /* eslint-disable @typescript-eslint/no-require-imports */
  require('../_layout');
  require('../sign-in/_layout');
  require('../sign-in/index');
  require('../sign-in/code');
  require('../(tabs)/_layout');
  require('../(tabs)/index');
  require('../offers/[assignmentId]');
  require('../jobs/[assignmentId]');
  /* eslint-enable @typescript-eslint/no-require-imports */
}, 120_000);

beforeEach(async () => {
  phoneNow = new Date('2026-12-24T05:00:00Z');
  serverNow = phoneNow;
  backend = new FakeBackend(() => serverNow);
  // Short attempts: a lost answer ends in a timeout quickly, as on a slow 3G link.
  mockServices = createTestServices({ fetch: backend.fetch, now: () => phoneNow, isDevelopment: false, timeoutMs: 300 });
  mockNetwork = 'online';
  await mockServices.preferenceStore.set('locale', 'en');
});

afterEach(() => jest.restoreAllMocks());

async function signIn() {
  await renderRouter('./src/app', { initialUrl: '/' });
  await fireEvent.press(await screen.findByTestId('welcome-sign-in'));
  await fireEvent.changeText(await screen.findByTestId('phone-input'), '0900000012');
  await fireEvent.press(screen.getByTestId('send-code'));
  await fireEvent.changeText(await screen.findByTestId('otp-input'), FAKE_CODE);
  await fireEvent.press(screen.getByTestId('verify-code'));
  await screen.findByRole('tab', { name: 'Jobs' });
}

async function openOffer() {
  await fireEvent.press(await screen.findByTestId(`offer-${OFFER_ID}`));
  await screen.findByTestId('offer-accept');
}

const answers = (path: string) => backend.requests.filter((request) => request.method === 'POST' && request.path === path);

const savedRow = () => [...mockServices.store.rows.values()].find((row) => row.resource === savedJobsResource.name && row.key === SAVED_JOBS_KEY);

describe('job offers', () => {
  it('lists the open offer with its pay exactly as the API sent it and the time left from respondBy', async () => {
    backend.offers.set(OFFER_ID, fakeOffer());
    await signIn();

    const card = await screen.findByTestId(`offer-${OFFER_ID}`);
    // The total as sent (ETB 1,700.00), not the sum of the lines (1,650.00): never computed.
    expect(within(card).getByText('ETB 1,700.00')).toBeOnTheScreen();
    expect(within(card).queryByText('ETB 1,650.00')).toBeNull();
    expect(within(card).getByText('House cleaning · 4 hours')).toBeOnTheScreen();
    expect(within(card).getByText('Example Zone North · about 4 km from you')).toBeOnTheScreen();
    expect(within(card).getByTestId('offer-countdown')).toHaveTextContent('Reply in 20 min');
    expect(within(card).getByLabelText('20 minutes left to reply')).toBeOnTheScreen();
    // No address before acceptance: the contract sends none, and the card says so.
    expect(within(card).getByText('Exact address shows after you accept.')).toBeOnTheScreen();

    await openOffer();
    // The pay lines, as sent.
    expect(screen.getByText('Hourly pay · 4 hours')).toBeOnTheScreen();
    expect(screen.getByText('ETB 1,600.00')).toBeOnTheScreen();
    expect(screen.getByText('ETB 50.00')).toBeOnTheScreen();
  });

  it('accepts on a slow network: the lost answer is retried with the same key, and the offer is accepted once', async () => {
    backend.offers.set(OFFER_ID, fakeOffer());
    await signIn();
    await openOffer();
    backend.loseNextAnswer('POST', ACCEPT_PATH);
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');

    await fireEvent.press(screen.getByTestId('offer-accept'));

    expect(await screen.findByTestId('job-customer', {}, { timeout: 5000 })).toHaveTextContent('Example');
    const sent = answers(ACCEPT_PATH);
    expect(sent).toHaveLength(2);
    expect(sent[0]?.headers['idempotency-key']).toMatch(/^[A-Za-z0-9-]{16,64}$/);
    expect(sent[1]?.headers['idempotency-key']).toBe(sent[0]?.headers['idempotency-key']);
    // No recordedAt: the body is the same on every try, whatever the phone's clock says.
    expect(sent.map((request) => request.body)).toEqual([{}, {}]);
    expect(backend.answered.get(OFFER_ID)).toBe(1);
    expect(screen).toHavePathname(`/jobs/${OFFER_ID}`);
    expect(announce).toHaveBeenCalledWith('Job accepted. It is in your upcoming jobs.');
  });

  it('two taps at once send one acceptance with one key (#80 review)', async () => {
    backend.offers.set(OFFER_ID, fakeOffer());
    await signIn();
    await openOffer();
    const button = screen.getByTestId('offer-accept');

    // Two presses in the same frame, before React renders the busy state.
    // (`fireEvent.press` twice would overlap two act() scopes; the host's click handler is the press.)
    const press = (button.props as { onClick: () => void }).onClick;
    await act(async () => {
      press();
      press();
    });

    expect(await screen.findByTestId('job-customer')).toBeOnTheScreen();
    expect(answers(ACCEPT_PATH)).toHaveLength(1);
    expect(backend.answered.get(OFFER_ID)).toBe(1);
  });

  it('an offer opened with 3 minutes left announces the real time left (#80 review)', async () => {
    backend.offers.set(OFFER_ID, fakeOffer({ respondBy: '2026-12-24T05:02:30Z' }));
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');
    await signIn();
    await openOffer();

    await waitFor(() => expect(announce).toHaveBeenCalledWith('3 minutes left to reply'));
    expect(announce).not.toHaveBeenCalledWith('5 minutes left to reply');
  });

  it('an answer it could not confirm says so; the next tap sends the same key and the offer is accepted once', async () => {
    backend.offers.set(OFFER_ID, fakeOffer());
    await signIn();
    await openOffer();
    for (let i = 0; i < 3; i++) backend.loseNextAnswer('POST', ACCEPT_PATH); // every automatic try

    await fireEvent.press(screen.getByTestId('offer-accept'));

    expect(await screen.findByTestId('offer-result', {}, { timeout: 5000 })).toHaveTextContent(/We could not confirm your answer/);
    expect(backend.answered.get(OFFER_ID)).toBe(1); // the server did it; the app could not see it

    await fireEvent.press(screen.getByTestId('offer-accept'));

    expect(await screen.findByTestId('job-customer', {}, { timeout: 5000 })).toBeOnTheScreen();
    const keys = new Set(answers(ACCEPT_PATH).map((request) => request.headers['idempotency-key']));
    expect(answers(ACCEPT_PATH)).toHaveLength(4);
    expect(keys.size).toBe(1);
    expect(backend.answered.get(OFFER_ID)).toBe(1);
  });

  it('409: the phone clock is behind, the server says the offer expired, and the screen says so', async () => {
    backend.offers.set(OFFER_ID, fakeOffer());
    await signIn();
    await openOffer();
    serverNow = new Date('2026-12-24T05:30:00Z'); // past respondBy (05:20) by the server's clock
    expect(screen.getByTestId('offer-countdown')).toHaveTextContent('Reply in 20 min'); // the phone thinks there is time
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');

    await fireEvent.press(screen.getByTestId('offer-accept'));

    expect(await screen.findByTestId('offer-result')).toHaveTextContent('The time to reply has passed. This offer has expired.');
    expect(screen.getByTestId('offer-status')).toHaveTextContent('Expired');
    expect(screen.queryByTestId('offer-accept')).toBeNull();
    expect(announce).toHaveBeenCalledWith('The time to reply has passed. This offer has expired.');
    expect(backend.answered.get(OFFER_ID)).toBeUndefined();
  });

  it('409 after an earlier answer was lost with the app closed: says the job is already accepted', async () => {
    backend.offers.set(OFFER_ID, fakeOffer());
    await signIn();
    await openOffer();
    // Accepted from this phone before, with a key the app no longer has (it was restarted).
    backend.offers.set(OFFER_ID, { ...fakeOffer(), status: 'ACCEPTED', allowedActions: [] });

    await fireEvent.press(screen.getByTestId('offer-accept'));

    expect(await screen.findByTestId('offer-result')).toHaveTextContent('You have already accepted this job.');
    expect(screen.getByTestId('offer-see-job')).toBeOnTheScreen();
  });

  it('declines with an optional reason, from the "Why not?" sheet', async () => {
    backend.offers.set(OFFER_ID, fakeOffer());
    await signIn();
    await openOffer();

    await fireEvent.press(screen.getByTestId('offer-decline'));
    expect(await screen.findByText('Why not?')).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('decline-reason-TOO_FAR'));
    expect(screen.getByTestId('decline-reason-TOO_FAR')).toBeSelected();
    await fireEvent.press(screen.getByTestId('decline-send'));

    expect(await screen.findByTestId('offer-result')).toHaveTextContent('Offer declined.');
    expect(screen.getByTestId('offer-status')).toHaveTextContent('Declined');
    const sent = answers(DECLINE_PATH);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.body).toEqual({ reasonCode: 'TOO_FAR' });
    expect(sent[0]?.headers['idempotency-key']).toMatch(/^[A-Za-z0-9-]{16,64}$/);
  });

  it('when the countdown reaches zero it announces it and reads the offer again; the server decides', async () => {
    backend.offers.set(OFFER_ID, fakeOffer({ respondBy: '2026-12-24T05:00:02Z' }));
    await signIn();
    await openOffer();
    const announce = jest.spyOn(AccessibilityInfo, 'announceForAccessibility');
    const reads = () => backend.requests.filter((request) => request.method === 'GET' && request.path === `/api/v1/provider/job-offers/${OFFER_ID}`).length;
    const before = reads();

    await act(async () => {
      phoneNow = new Date('2026-12-24T05:00:03Z');
      serverNow = phoneNow;
    });

    expect(await screen.findByTestId('offer-status', {}, { timeout: 4000 })).toHaveTextContent('Expired');
    expect(reads()).toBeGreaterThan(before);
    expect(announce).toHaveBeenCalledWith('Time to reply is up');
  });
});

describe('upcoming jobs offline', () => {
  it('keeps an accepted job readable offline: the minimum, encrypted, shown without a request', async () => {
    const offer = fakeOffer({ status: 'ACCEPTED', allowedActions: [] });
    backend.jobs.set(OFFER_ID, fakeJobFor(offer));
    await signIn();
    expect(await screen.findByTestId(`job-${OFFER_ID}`)).toBeOnTheScreen();

    // Stored encrypted (the test cipher reverses the text), and without what no screen needs offline.
    const row = savedRow();
    expect(row?.payload).not.toContain('Example');
    const saved = await mockServices.cache.read(savedJobsResource, SAVED_JOBS_KEY);
    const job = saved?.value.jobs[0];
    expect(job?.details).toEqual({
      serviceAddress: { values: { house_number: 'Example 12', landmark: 'Example: behind the example building, blue gate' } },
      customerFirstName: 'Example',
      customerNotes: 'The gate is the green one; please ring twice.',
    });
    expect(JSON.stringify(saved?.value)).not.toMatch(/latitude|team|Sample|allowedActions|0194a1b2-3c00-7d00-8e00-000000000e1?0/);
    // The map pin is not kept, not even as the address's LOCATION value (MF1 of the #80 review).
    expect(JSON.stringify(saved?.value)).not.toContain('9.0000,38.7500');

    // The network goes. The job screen opens from what is saved on the phone, without a request.
    mockNetwork = 'offline';
    const before = backend.requests.length;
    await fireEvent.press(screen.getByTestId(`job-${OFFER_ID}`));

    expect(await screen.findByTestId('job-customer')).toHaveTextContent('Example');
    expect(screen.getByTestId('job-notes')).toHaveTextContent('The gate is the green one; please ring twice.');
    expect(screen.getByTestId('job-address')).toHaveTextContent(/House number.*Example 12/);
    expect(screen.getByTestId('job-status')).toHaveTextContent('Saved');
    expect(screen.getByText('You are offline')).toBeOnTheScreen();
    expect(backend.requests.slice(before).filter((request) => request.path.startsWith('/api/v1/provider/'))).toHaveLength(0);
  });

  it('deletes a job once it has passed the visit end plus the retention', async () => {
    backend.jobs.set(OFFER_ID, fakeJobFor(fakeOffer()));
    await signIn();
    expect(await screen.findByTestId(`job-${OFFER_ID}`)).toBeOnTheScreen();
    expect(savedRow()).toBeDefined();

    // The visit ended at 09:00; offlineRetainUntil is 11:00. Offline at 11:01, the job is gone:
    // not shown, and deleted from the phone.
    mockNetwork = 'offline';
    phoneNow = new Date('2026-12-26T11:01:00Z');
    await fireEvent.press(screen.getByTestId(`job-${OFFER_ID}`));

    expect(await screen.findByTestId('job-offline-no-copy')).toBeOnTheScreen();
    expect(screen.queryByTestId('job-customer')).toBeNull();
    await waitFor(() => expect(savedRow()).toBeUndefined());
  });

  it('a job screen left open past the retention stops showing the job and deletes it (#80 review)', async () => {
    backend.jobs.set(OFFER_ID, fakeJobFor(fakeOffer()));
    await signIn();
    await fireEvent.press(await screen.findByTestId(`job-${OFFER_ID}`));
    expect(await screen.findByTestId('job-customer')).toBeOnTheScreen();

    await act(async () => {
      phoneNow = new Date('2026-12-26T11:00:01Z'); // offlineRetainUntil was 11:00
    });

    expect(await screen.findByTestId('job-expired', {}, { timeout: 3000 })).toBeOnTheScreen();
    expect(screen.queryByTestId('job-customer')).toBeNull();
    await waitFor(() => expect(savedRow()).toBeUndefined());
  });

  it('the Jobs tab left open past the retention deletes the job, not only hides it (#80 review)', async () => {
    backend.jobs.set(OFFER_ID, fakeJobFor(fakeOffer()));
    await signIn();
    expect(await screen.findByTestId(`job-${OFFER_ID}`)).toBeOnTheScreen();
    expect(savedRow()).toBeDefined();

    await act(async () => {
      phoneNow = new Date('2026-12-26T11:00:01Z');
    });

    await waitFor(() => expect(screen.queryByTestId(`job-${OFFER_ID}`)).toBeNull(), { timeout: 3000 });
    await waitFor(() => expect(savedRow()).toBeUndefined());
  });

  it('deletes what it kept of a job the server no longer gives this provider (404)', async () => {
    backend.jobs.set(OFFER_ID, fakeJobFor(fakeOffer()));
    await signIn();
    expect(await screen.findByTestId(`job-${OFFER_ID}`)).toBeOnTheScreen();
    expect(savedRow()).toBeDefined();
    backend.jobs.delete(OFFER_ID); // released by staff meanwhile

    await fireEvent.press(screen.getByTestId(`job-${OFFER_ID}`));

    expect(await screen.findByTestId('job-gone')).toHaveTextContent(/This job is no longer yours/);
    await waitFor(() => expect(savedRow()).toBeUndefined());
  });

  it('sign-out deletes the saved jobs with the key', async () => {
    backend.jobs.set(OFFER_ID, fakeJobFor(fakeOffer()));
    await signIn();
    expect(await screen.findByTestId(`job-${OFFER_ID}`)).toBeOnTheScreen();
    expect(savedRow()).toBeDefined();

    await fireEvent.press(screen.getByRole('tab', { name: 'Profile' }));
    await fireEvent.press(await screen.findByTestId('sign-out'));

    expect(await screen.findByTestId('welcome-sign-in')).toBeOnTheScreen();
    expect(savedRow()).toBeUndefined();
    expect(mockServices.cipher.destroyed).toBe(1);
  });
});
