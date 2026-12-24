#!/usr/bin/env node
// Fails when the root package-lock.json installs React more than once.
//
//   node scripts/check-single-react.mjs [path/to/package-lock.json]
//
// Every JavaScript app shares one npm workspace. When two apps ask for different react or
// react-dom versions, npm quietly installs a second copy inside one app's node_modules
// (root `overrides` do not stop it: they don't apply to a workspace's own dependencies).
// Two copies of React in one bundle break hooks at runtime, and react-dom refuses a react
// of another version. Expo pins the version (`expo/bundledNativeModules.json`), so every
// app declares exactly that version.
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const SINGLE_COPY = ['react', 'react-dom'];

/** Every install location of each package in `names`, from a lockfile's `packages` map. */
export function installsOf(lockfile, names = SINGLE_COPY) {
  const installs = Object.fromEntries(names.map((name) => [name, []]));
  for (const [path, info] of Object.entries(lockfile.packages ?? {})) {
    const index = path.lastIndexOf('node_modules/');
    if (index === -1 || info.link) {
      continue;
    }
    const name = path.slice(index + 'node_modules/'.length);
    if (Object.hasOwn(installs, name)) {
      installs[name].push({ path, version: info.version });
    }
  }
  return installs;
}

/** One error per package installed more than once. */
export function checkSingleReact(lockfile, names = SINGLE_COPY) {
  const errors = [];
  for (const [name, found] of Object.entries(installsOf(lockfile, names))) {
    if (found.length > 1) {
      const where = found.map(({ path, version }) => `${version} at ${path}`).join(', ');
      errors.push(
        `${name} is installed ${found.length} times (${where}). Make every app's package.json ` +
          `ask for the same ${name} version, the one Expo pins, then run npm install.`,
      );
    }
  }
  return errors;
}

function main(argv) {
  const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
  const file = argv[0] ?? join(root, 'package-lock.json');
  const errors = checkSingleReact(JSON.parse(readFileSync(file, 'utf8')));
  for (const error of errors) {
    console.error(`error: ${error}`);
  }
  if (errors.length === 0) {
    const versions = Object.entries(installsOf(JSON.parse(readFileSync(file, 'utf8'))))
      .map(([name, found]) => `${name}@${found[0]?.version ?? 'none'}`)
      .join(', ');
    console.log(`One React for the whole workspace: ${versions}.`);
  }
  return errors.length === 0 ? 0 : 1;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  process.exitCode = main(process.argv.slice(2));
}
