// File access for the tests, in JavaScript so that the package's TypeScript stays free of
// Node types (tsconfig.base.json has "types": []). Types: files.d.mts.
import { existsSync } from 'node:fs';

/** Whether tokens.css is in the package root. */
export function tokensCssExists() {
  return existsSync(new URL('../tokens.css', import.meta.url));
}

/** Whether the tests run under `npm run generate`, the one run allowed to write tokens.css. */
export function isGenerating() {
  return process.env.npm_lifecycle_event === 'generate';
}
