// Whether the device is online, from expo-network. "unknown" (state not reported yet) is
// treated as online: requests are tried and fail on their own if there is no network.
import { useNetworkState, type NetworkState } from 'expo-network';

export type NetworkStatus = 'online' | 'offline' | 'unknown';

export function networkStatusOf(state: NetworkState): NetworkStatus {
  if (state.isConnected === false || state.isInternetReachable === false) {
    return 'offline';
  }
  if (state.isConnected === true) {
    return 'online';
  }
  return 'unknown';
}

export function useNetworkStatus(): NetworkStatus {
  return networkStatusOf(useNetworkState());
}
