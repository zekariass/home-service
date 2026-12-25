import "server-only";

import { toQR } from "toqr";

/*
 * The check-in QR code (fulfilment.yaml CustomerCheckInCode.qrValue), drawn on the server as an
 * SVG path: the value never reaches a third-party service, a client script or a URL. toqr encodes
 * the value into a square bitmap, row by row, 1 for a dark module.
 */

/** The light margin around the code, in modules, that scanners expect. */
const QUIET_ZONE = 4;

export interface QrDrawing {
  /** The width and height of the drawing, in modules, quiet zone included. */
  readonly size: number;
  /** One square per dark module, as SVG path data. */
  readonly path: string;
}

export function qrDrawing(value: string): QrDrawing | null {
  if (value === "") return null;
  const bitmap = toQR(value);
  const modules = Math.round(Math.sqrt(bitmap.length));
  if (modules * modules !== bitmap.length || modules === 0) return null;
  const parts: string[] = [];
  for (let row = 0; row < modules; row += 1) {
    for (let column = 0; column < modules; column += 1) {
      if (bitmap[row * modules + column] === 1) parts.push(`M${column + QUIET_ZONE} ${row + QUIET_ZONE}h1v1h-1z`);
    }
  }
  return { size: modules + QUIET_ZONE * 2, path: parts.join("") };
}
