// The phone's position, for the address pin's "Use my location" (expo-location). Asked only when
// the customer taps the button, and only while the app is in use: never in the background,
// never stored apart from the address the customer saves, never logged.
import * as Location from 'expo-location';

export interface Coordinates {
  readonly latitude: number;
  readonly longitude: number;
}

export type LocateResult =
  | { readonly status: 'located'; readonly coordinates: Coordinates }
  | { readonly status: 'denied' }
  | { readonly status: 'unavailable' };

export interface DeviceLocation {
  locate(): Promise<LocateResult>;
}

/** How long a position may take before the customer is asked to enter it instead. */
const LOCATE_TIMEOUT_MS = 20_000;

export const deviceLocation: DeviceLocation = {
  async locate() {
    try {
      const permission = await Location.requestForegroundPermissionsAsync();
      if (!permission.granted) {
        return { status: 'denied' };
      }
      const position = await Promise.race([
        Location.getCurrentPositionAsync({ accuracy: Location.Accuracy.Balanced }),
        new Promise<null>((resolve) => setTimeout(() => resolve(null), LOCATE_TIMEOUT_MS)),
      ]);
      if (position === null) {
        return { status: 'unavailable' };
      }
      return { status: 'located', coordinates: { latitude: position.coords.latitude, longitude: position.coords.longitude } };
    } catch {
      return { status: 'unavailable' };
    }
  },
};

/**
 * A pin as the address schema's LOCATION value: `latitude,longitude` in WGS 84 decimal degrees.
 * Six decimals (about 0.1 m) is what a phone's position can say; the server stores it as given
 * (OPEN-QUESTION, customer.yaml Q3: how precise a stored pin is).
 */
export function formatLocation(coordinates: Coordinates): string {
  return `${coordinates.latitude.toFixed(6)},${coordinates.longitude.toFixed(6)}`;
}

/** The coordinates of a LOCATION value, or undefined when it is not one or is out of range. */
export function parseLocation(value: string | undefined): Coordinates | undefined {
  const match = value?.trim().match(/^(-?\d{1,2}(?:\.\d+)?),\s*(-?\d{1,3}(?:\.\d+)?)$/);
  if (match === null || match === undefined) {
    return undefined;
  }
  const latitude = Number(match[1]);
  const longitude = Number(match[2]);
  return validCoordinates(latitude, longitude) ? { latitude, longitude } : undefined;
}

export function validCoordinates(latitude: number, longitude: number): boolean {
  return Number.isFinite(latitude) && Number.isFinite(longitude) && Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180;
}
