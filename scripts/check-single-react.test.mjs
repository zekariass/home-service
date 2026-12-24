import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

import { checkSingleReact } from './check-single-react.mjs';

const lock = (packages) => ({ lockfileVersion: 3, packages });
const workspace = {
  '': { name: 'home-service' },
  'home-website': { version: '0.1.0' },
  'node_modules/home-website': { resolved: 'home-website', link: true },
};

test('passes when react and react-dom are installed once', () => {
  const errors = checkSingleReact(
    lock({
      ...workspace,
      'node_modules/react': { version: '19.3.0' },
      'node_modules/react-dom': { version: '19.3.0' },
      'node_modules/react-is': { version: '19.3.1' },
    }),
  );
  assert.deepEqual(errors, []);
});

test('fails when an app gets its own nested react of another version', () => {
  const errors = checkSingleReact(
    lock({
      ...workspace,
      'node_modules/react': { version: '19.3.0' },
      'node_modules/react-dom': { version: '19.3.0' },
      'home-website/node_modules/react': { version: '19.3.1' },
    }),
  );
  assert.equal(errors.length, 1);
  assert.match(errors[0], /^react is installed 2 times \(19\.3\.0 at node_modules\/react, 19\.3\.1 at home-website\/node_modules\/react\)/);
});

test('fails on a second copy even when the version is the same', () => {
  const errors = checkSingleReact(
    lock({
      ...workspace,
      'node_modules/react-dom': { version: '19.3.0' },
      'node_modules/expo-router/node_modules/react-dom': { version: '19.3.0' },
    }),
  );
  assert.equal(errors.length, 1);
  assert.match(errors[0], /^react-dom is installed 2 times/);
});

test('passes the repository lockfile', () => {
  const lockfile = JSON.parse(readFileSync(new URL('../package-lock.json', import.meta.url), 'utf8'));
  assert.deepEqual(checkSingleReact(lockfile), []);
});
