// The device's in-app browser for the gateway's page (expo-web-browser, mocked: the native module
// does not run in Jest). What the app asks of the browser, and how its answers map.
import * as WebBrowser from 'expo-web-browser';

import { devicePaymentBrowser } from '../browser';

jest.mock('expo-web-browser', () => ({
  openBrowserAsync: jest.fn(),
  WebBrowserResultType: { CANCEL: 'cancel', DISMISS: 'dismiss', OPENED: 'opened', LOCKED: 'locked' },
}));

const openBrowserAsync = WebBrowser.openBrowserAsync as jest.MockedFunction<typeof WebBrowser.openBrowserAsync>;
const URL = 'https://gateway.example.test/pay/fake-session';

afterEach(() => openBrowserAsync.mockReset());

describe('devicePaymentBrowser', () => {
  it("opens the page in the app's own task on Android, without a share item", async () => {
    openBrowserAsync.mockResolvedValue({ type: WebBrowser.WebBrowserResultType.OPENED });
    await devicePaymentBrowser.open(URL);
    expect(openBrowserAsync).toHaveBeenCalledTimes(1);
    expect(openBrowserAsync).toHaveBeenCalledWith(URL, expect.objectContaining({ createTask: false, enableDefaultShareMenuItem: false, readerMode: false }));
  });

  it('answers opened on Android, closed when the customer closes the page on iOS, and failed otherwise', async () => {
    openBrowserAsync.mockResolvedValueOnce({ type: WebBrowser.WebBrowserResultType.OPENED });
    await expect(devicePaymentBrowser.open(URL)).resolves.toBe('opened');
    openBrowserAsync.mockResolvedValueOnce({ type: WebBrowser.WebBrowserResultType.CANCEL });
    await expect(devicePaymentBrowser.open(URL)).resolves.toBe('closed');
    openBrowserAsync.mockResolvedValueOnce({ type: WebBrowser.WebBrowserResultType.DISMISS });
    await expect(devicePaymentBrowser.open(URL)).resolves.toBe('closed');
    openBrowserAsync.mockResolvedValueOnce({ type: WebBrowser.WebBrowserResultType.LOCKED });
    await expect(devicePaymentBrowser.open(URL)).resolves.toBe('failed');
    openBrowserAsync.mockRejectedValueOnce(new Error(`no browser for ${URL}`));
    await expect(devicePaymentBrowser.open(URL)).resolves.toBe('failed');
  });
});
