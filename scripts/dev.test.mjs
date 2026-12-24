import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Writable } from 'node:stream';
import { after, describe, test } from 'node:test';
import { fileURLToPath } from 'node:url';

import {
  APPS,
  describePlan,
  isHealthUp,
  isMetroRunning,
  isPortInUse,
  lineSplitter,
  npmCommand,
  parseArgs,
  parseDuration,
  startStack,
  stripAnsi,
} from './dev.mjs';

const SCRIPT = fileURLToPath(new URL('./dev.mjs', import.meta.url));

describe('arguments', () => {
  test('defaults: start the local services and every app, 15 minute timeout', () => {
    assert.deepEqual(parseArgs([]), { dryRun: false, smoke: false, skipInfra: false, help: false, timeoutMs: 900_000, logDir: null });
  });

  test('reads every option', () => {
    assert.deepEqual(parseArgs(['--smoke', '--skip-infra', '--dry-run', '--timeout', '90s', '--log-dir', 'logs']), {
      dryRun: true,
      smoke: true,
      skipInfra: true,
      help: false,
      timeoutMs: 90_000,
      logDir: 'logs',
    });
  });

  test('rejects an unknown option and a missing value', () => {
    assert.throws(() => parseArgs(['--smok']), /unknown option: --smok/);
    assert.throws(() => parseArgs(['--timeout']), /--timeout needs a value/);
    assert.throws(() => parseArgs(['--log-dir', '--smoke']), /--log-dir needs a value/);
  });

  test('durations in minutes, seconds, milliseconds or plain seconds', () => {
    assert.equal(parseDuration('15m'), 900_000);
    assert.equal(parseDuration('90s'), 90_000);
    assert.equal(parseDuration('500ms'), 500);
    assert.equal(parseDuration('20'), 20_000);
    assert.throws(() => parseDuration('1.5m'), /not a duration/);
    assert.throws(() => parseDuration('soon'), /not a duration/);
  });
});

describe('commands', () => {
  test('runs npm through the npm CLI script that started it, with this Node, on every OS', () => {
    for (const platform of ['win32', 'linux', 'darwin']) {
      assert.deepEqual(npmCommand(['run', 'api'], { env: { npm_execpath: '/x/npm-cli.js' }, platform, execPath: '/bin/node' }), {
        file: '/bin/node',
        args: ['/x/npm-cli.js', 'run', 'api'],
        shell: false,
      });
    }
  });

  test('without npm_execpath: npm from the PATH, through a shell on Windows only', () => {
    assert.deepEqual(npmCommand(['run', 'api'], { env: {}, platform: 'win32' }), { file: 'npm.cmd', args: ['run', 'api'], shell: true });
    assert.deepEqual(npmCommand(['run', 'api'], { env: {}, platform: 'linux' }), { file: 'npm', args: ['run', 'api'], shell: false });
  });

  test('every app has a fixed port, and the Expo and website ports are passed explicitly', () => {
    assert.deepEqual(
      APPS.map((app) => [app.name, app.port]),
      [
        ['api', 8080],
        ['admin', 3001],
        ['website', 3000],
        ['provider', 8081],
      ],
    );
    const npm = Object.fromEntries(APPS.map((app) => [app.name, app.npm.join(' ')]));
    assert.equal(npm.api, 'run api');
    assert.equal(npm.admin, 'run admin');
    assert.match(npm.website, /-w home-website -- --port 3000$/);
    assert.match(npm.provider, /-w home-provider -- --port 8081$/);
  });

  test('the root package.json scripts the apps use exist', () => {
    const scripts = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')).scripts;
    assert.equal(scripts.dev, 'node scripts/dev.mjs');
    for (const name of ['api', 'admin', 'infra:up']) assert.ok(scripts[name], `missing root script ${name}`);
    assert.match(scripts['infra:up'], /docker compose up -d --wait/);
    assert.match(scripts.admin, /-w home-admin/);
  });

  test('the dry run lists every step and its readiness URL, and starts nothing', () => {
    const result = spawnSync(process.execPath, [SCRIPT, '--dry-run'], { encoding: 'utf8', timeout: 10_000 });
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /infra\s+npm run infra:up/);
    for (const app of APPS) {
      assert.ok(result.stdout.includes(`npm ${app.npm.join(' ')}`), app.name);
      assert.ok(result.stdout.includes(app.ready.url), app.ready.url);
    }
    assert.match(describePlan({ skipInfra: true, smoke: true, timeoutMs: 600_000 }), /--skip-infra[\s\S]*within 10 min/);
  });

  test('--help prints the usage, and a wrong option exits 2', () => {
    assert.match(spawnSync(process.execPath, [SCRIPT, '--help'], { encoding: 'utf8' }).stdout, /^Usage: npm run dev/);
    const wrong = spawnSync(process.execPath, [SCRIPT, '--nope'], { encoding: 'utf8' });
    assert.equal(wrong.status, 2);
    assert.match(wrong.stderr, /unknown option: --nope/);
  });
});

describe('readiness checks', () => {
  test('the API is ready when its health is UP', () => {
    assert.equal(isHealthUp(200, '{"status":"UP","components":{"db":{"status":"UP"}}}'), true);
    assert.equal(isHealthUp(503, '{"status":"DOWN"}'), false);
    assert.equal(isHealthUp(200, '{"status":"OUT_OF_SERVICE"}'), false);
    assert.equal(isHealthUp(200, '<html>'), false);
  });

  test('the provider app is ready when Metro says it is running', () => {
    assert.equal(isMetroRunning(200, 'packager-status:running'), true);
    assert.equal(isMetroRunning(200, 'something else'), false);
    assert.equal(isMetroRunning(404, 'packager-status:running'), false);
  });
});

describe('output', () => {
  test('splits chunks into lines across chunk boundaries and line endings', () => {
    const lines = [];
    const splitter = lineSplitter((line) => lines.push(line));
    splitter.push('one\r\ntw');
    splitter.push('o\nthr');
    splitter.push('ee');
    assert.deepEqual(lines, ['one', 'two']);
    splitter.end();
    assert.deepEqual(lines, ['one', 'two', 'three']);
  });

  test('keeps the last version of a line rewritten with carriage returns', () => {
    const lines = [];
    const splitter = lineSplitter((line) => lines.push(line));
    splitter.push('10%\r50%\r100%\n');
    assert.deepEqual(lines, ['100%']);
  });

  test('strips colour codes for the log files', () => {
    assert.equal(stripAnsi('\x1b[32mready\x1b[0m in \x1b[1m2s\x1b[22m'), 'ready in 2s');
  });
});

// Stub apps: small Node processes that stand in for the real ones.
const NODE = process.execPath;
const stub = (code) => ({ file: NODE, args: ['-e', code], shell: false });
const server = (port, { status = 200, body = 'ok', after = 0 } = {}) =>
  stub(
    `console.log('starting'); setTimeout(() => require('http')` +
      `.createServer((q, s) => { s.statusCode = ${status}; s.end(${JSON.stringify(body)}); })` +
      `.listen(${port}, '127.0.0.1', () => console.log('listening on ${port}')), ${after});`,
  );
const okCheck = (status) => status === 200;

function freePort() {
  return new Promise((done, reject) => {
    const probe = createServer();
    probe.once('error', reject);
    probe.listen(0, '127.0.0.1', () => {
      const { port } = probe.address();
      probe.close(() => done(port));
    });
  });
}

function capture() {
  let text = '';
  const out = new Writable({
    write(chunk, _encoding, callback) {
      text += chunk;
      callback();
    },
  });
  return { out, text: () => text };
}

async function stubApp(name, options) {
  const port = await freePort();
  return {
    name,
    title: name.toUpperCase(),
    port,
    url: `http://127.0.0.1:${port}`,
    command: server(port, options),
    ready: { url: `http://127.0.0.1:${port}/`, expect: 'HTTP 200', check: okCheck },
  };
}

const quickInfra = { name: 'infra', title: 'stub services', command: stub("console.log('services up')") };
const fast = { probeIntervalMs: 100, stopGraceMs: 5000 };

describe('supervisor', { timeout: 60_000 }, () => {
  const dirs = [];
  after(() => dirs.forEach((dir) => rmSync(dir, { recursive: true, force: true })));

  test('smoke mode: starts the services, then every app; passes once all answer, then stops them all', async () => {
    const apps = [await stubApp('one'), await stubApp('two', { after: 300 })];
    const logDir = mkdtempSync(join(tmpdir(), 'dev-test-'));
    dirs.push(logDir);
    const { out, text } = capture();
    const code = await startStack({ apps, infra: quickInfra, smoke: true, timeoutMs: 20_000, logDir, out, ...fast }).done;

    assert.equal(code, 0, text());
    assert.match(text(), /^infra \| services up$/m);
    assert.match(text(), /^one   \| listening on \d+$/m);
    assert.match(text(), /^two   \| listening on \d+$/m);
    assert.match(text(), /ONE is ready at/);
    assert.match(text(), /TWO is ready at/);
    assert.match(text(), /Smoke test passed/);
    assert.ok(text().indexOf('services up') < text().indexOf('Starting ONE, TWO'), 'the services start first');
    for (const app of apps) assert.equal(await isPortInUse(app.port), false, `${app.name} was stopped`);
    assert.match(readFileSync(join(logDir, 'one.log'), 'utf8'), /^starting\nlistening on \d+\n$/);
    assert.match(readFileSync(join(logDir, 'infra.log'), 'utf8'), /services up/);
  });

  test('an app that exits with an error stops the others, and its last lines are shown', async () => {
    const long = await stubApp('long');
    const broken = { ...(await stubApp('broken')), command: stub("console.log('cannot connect'); process.exit(3)") };
    const { out, text } = capture();
    const code = await startStack({ apps: [long, broken], infra: quickInfra, smoke: false, timeoutMs: 20_000, out, ...fast }).done;

    assert.equal(code, 1);
    assert.match(text(), /BROKEN stopped \(exit code 3\): stopping everything/);
    assert.match(text(), /---- last \d+ lines of broken ----\nbroken \| cannot connect/);
    assert.match(text(), /Stopping long/);
    assert.equal(await isPortInUse(long.port), false, 'the other app was stopped');
  });

  test('smoke mode fails when an app does not answer in time, and shows every app\'s last lines', async () => {
    const good = await stubApp('good');
    const sick = await stubApp('sick', { status: 503, body: 'warming up' });
    const { out, text } = capture();
    const code = await startStack({ apps: [good, sick], infra: quickInfra, smoke: true, timeoutMs: 1500, out, ...fast }).done;

    assert.equal(code, 1);
    assert.match(text(), /SICK did not answer at .* within 2 s \(last: HTTP 503\)/);
    assert.match(text(), /Smoke test failed: SICK did not answer in time/);
    assert.match(text(), /---- last \d+ lines of good ----/);
    assert.match(text(), /---- last \d+ lines of sick ----/);
    assert.equal(await isPortInUse(good.port), false);
    assert.equal(await isPortInUse(sick.port), false);
  });

  test('smoke mode fails when an app exits, even successfully, before every app answered', async () => {
    const quitter = { ...(await stubApp('quitter')), command: stub("console.log('done already')") };
    const slow = await stubApp('slow', { after: 3000 });
    const { out, text } = capture();
    const code = await startStack({ apps: [quitter, slow], infra: quickInfra, smoke: true, timeoutMs: 20_000, out, ...fast }).done;

    assert.equal(code, 1);
    assert.match(text(), /QUITTER exited before the smoke test finished/);
  });

  test('a busy port fails before anything starts', async () => {
    const app = await stubApp('app');
    const blocker = createServer().listen(app.port, '127.0.0.1');
    await new Promise((done) => blocker.once('listening', done));
    try {
      const { out, text } = capture();
      const code = await startStack({ apps: [app], infra: quickInfra, out, ...fast }).done;
      assert.equal(code, 1);
      assert.match(text(), new RegExp(`Port ${app.port} \\(APP\\) is already in use`));
      assert.doesNotMatch(text(), /services up|starting/);
    } finally {
      blocker.close();
    }
  });

  test('when the local services fail, no app starts', async () => {
    const app = await stubApp('app');
    const infra = { name: 'infra', title: 'stub services', command: stub("console.error('Cannot connect to the Docker daemon'); process.exit(1)") };
    const { out, text } = capture();
    const code = await startStack({ apps: [app], infra, out, ...fast }).done;

    assert.equal(code, 1);
    assert.match(text(), /The local services did not start \(exit code 1\)\. Is Docker running\?/);
    assert.match(text(), /infra \| Cannot connect to the Docker daemon/);
    assert.doesNotMatch(text(), /starting/);
  });

  test('stop (Ctrl+C) stops every app and exits 0; --skip-infra starts no services', async () => {
    const apps = [await stubApp('one'), await stubApp('two')];
    const { out, text } = capture();
    const stack = startStack({ apps, infra: quickInfra, skipInfra: true, out, ...fast });
    const deadline = Date.now() + 20_000;
    while (!text().includes('Press Ctrl+C') && Date.now() < deadline) await new Promise((done) => setTimeout(done, 50));
    assert.match(text(), /Everything is running:/);

    const code = await stack.stop();
    assert.equal(code, 0);
    assert.doesNotMatch(text(), /services up/);
    for (const app of apps) assert.equal(await isPortInUse(app.port), false, `${app.name} was stopped`);
  });
});
