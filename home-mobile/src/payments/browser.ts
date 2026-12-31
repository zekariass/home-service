// The gateway's hosted payment page, opened in the in-app browser (expo-web-browser, SDK 58): an
// SFSafariViewController on iOS and a Chrome Custom Tab on Android. The app never sees what the
// customer types there, and never loads the page in its own web view.
//
// The URL is a credential for one payment (billing.yaml CustomerPaymentAttempt `checkoutUrl`): it
// is opened only when it is https without credentials (model.ts safeCheckoutUrl), never logged,
// stored or put in an error, and the browser's share item is off so it is not passed on by mistake.
//
// Coming back. On iOS `openBrowserAsync` resolves when the customer closes the page; on Android it
// resolves as soon as the tab is open ('opened'), and the app learns of the return when it comes
// back to the foreground (AppState). Either way the app then tells the server
// (recordMyPaymentAttemptReturn) and reads the attempt: the return proves nothing (Design §8.5).
// OPEN-QUESTION (mobile return URL; P1.M3 pull request): the gateway request has no return URL
// yet (D2, "gateway return URLs"), so the page cannot send the customer back to the app by
// itself (`openAuthSessionAsync` with a `homemobile://` redirect would). Until it does, the
// customer closes the page and the app falls back to reading the attempt.
//
// Android task (expo-web-browser 58.1, CustomTabsActivitiesHelper.startCustomTabs). By default
// (`createTask` and `useProxyActivity` true) the tab opens through a proxy activity in a task of
// its own, which always has its own entry in Recents: the gateway's page would sit there beside
// the app. With `createTask: false` the tab opens in the app's own task instead: one entry in
// Recents (the app, with the page on top). The return is detected the same way: `openBrowserAsync`
// still resolves 'opened' at once, the app's activity goes to the background under the tab, and
// comes back to the foreground when the tab closes (AppState). The cost: the app's activity is
// singleTask (Expo's default), so opening the app from its launcher icon while the page is open
// closes the page. The app then records the return and reads the attempt as after any return, and
// the customer opens the page again with "Continue to the payment page". (Read from the library's
// source; to be checked on a device, P1.M3 follow-ups pull request.)
import * as WebBrowser from 'expo-web-browser';

/** What opening the page ended with. */
export type BrowserOutcome =
  /** The customer closed the page (iOS): they are back. */
  | 'closed'
  /** The page is open (Android): the return is the app coming back to the foreground. */
  | 'opened'
  /** The page could not be opened (another browser session is open, or no browser). */
  | 'failed';

export interface PaymentBrowser {
  open(url: string): Promise<BrowserOutcome>;
}

export const devicePaymentBrowser: PaymentBrowser = {
  async open(url) {
    try {
      const result = await WebBrowser.openBrowserAsync(url, {
        enableDefaultShareMenuItem: false,
        showTitle: true,
        readerMode: false,
        dismissButtonStyle: 'close',
        createTask: false,
      });
      if (result.type === WebBrowser.WebBrowserResultType.OPENED) {
        return 'opened';
      }
      if (result.type === WebBrowser.WebBrowserResultType.LOCKED) {
        return 'failed';
      }
      return 'closed';
    } catch {
      // Nothing of the URL or the error is logged.
      return 'failed';
    }
  },
};
