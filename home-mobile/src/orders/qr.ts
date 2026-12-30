// The check-in QR code (fulfilment.yaml CustomerCheckInCode.qrValue), drawn on the phone: the
// value never goes to a QR service, a URL or a log. toqr (0.1.1, MIT, no dependencies, the same
// encoder the website uses, home-website/features/orders/qr.ts) encodes it into a square bitmap,
// row by row, 1 for a dark module. The screen draws each row's runs of dark modules as views,
// so no native SVG module is needed.
import { toQR } from 'toqr';

/** Error correction level M: about 15% of the code can be damaged and still read (toqr's ECLevel.M is 0). */
const QR_LEVEL_M = 0 as Parameters<typeof toQR>[1];

/** The light margin around the code, in modules, that scanners expect. */
export const QUIET_ZONE = 4;

export interface QrRun {
  readonly start: number;
  readonly length: number;
}

export interface QrMatrix {
  /** Modules per side, without the quiet zone. */
  readonly modules: number;
  /** For each row, its runs of dark modules. */
  readonly rows: readonly (readonly QrRun[])[];
}

export function qrMatrix(value: string): QrMatrix | null {
  if (value.length === 0) {
    return null;
  }
  let bitmap: Uint8Array;
  try {
    bitmap = toQR(value, QR_LEVEL_M);
  } catch {
    return null;
  }
  const modules = Math.round(Math.sqrt(bitmap.length));
  if (modules === 0 || modules * modules !== bitmap.length) {
    return null;
  }
  const rows: QrRun[][] = [];
  for (let row = 0; row < modules; row++) {
    const runs: QrRun[] = [];
    let start = -1;
    for (let column = 0; column <= modules; column++) {
      const dark = column < modules && bitmap[row * modules + column] === 1;
      if (dark && start < 0) {
        start = column;
      } else if (!dark && start >= 0) {
        runs.push({ start, length: column - start });
        start = -1;
      }
    }
    rows.push(runs);
  }
  return { modules, rows };
}
