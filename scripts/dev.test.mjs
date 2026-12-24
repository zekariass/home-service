import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Writable } from 'node:stream';
import { after, describe, test } from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';

import {
  APPS,
  describePlan,
  fileTime,
  isHealthUp,
  isMetroRunning,
  isPortInUse,
  lineSplitter,
  npmCommand,
  parseArgs,
  parseDuration,
  parseProcessList,
  startStack,
  stripAnsi,
  treeOf,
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

describe('Windows process trees', () => {
  const list = parseProcessList(
    ['10 1 100', '11 10 110', '12 11 120', '13 99 130', '14 12 90', '20 777 200', 'junk', ''].join('\r\n'),
  );

  test('reads the process list', () => {
    assert.equal(list.size, 6);
    assert.deepEqual(list.get(11), { pid: 11, ppid: 10, created: 110n });
  });

  test('finds every descendant of a live root, but not a reused parent PID', () => {
    // 14 claims parent 12 but is older than 12: its parent was another process with PID 12.
    assert.deepEqual(treeOf([{ pid: 10, created: 100n }], list).map((p) => p.pid).sort(), [10, 11, 12]);
  });

  test('a root that has exited is still the parent of what it started', () => {
    const orphans = parseProcessList('11 10 110\n12 11 120\n');
    assert.deepEqual(treeOf([{ pid: 10, created: 100n }], orphans).map((p) => p.pid).sort(), [11, 12]);
    // Never seen alive: only processes created after it was spawned count.
    assert.deepEqual(treeOf([{ pid: 10, ppid: 1, created: null, notBefore: 115n }], orphans), []);
    assert.deepEqual(treeOf([{ pid: 10, ppid: 1, created: null, notBefore: 105n }], orphans).map((p) => p.pid).sort(), [11, 12]);
  });

  test('a PID that now belongs to a newer process is not killed', () => {
    assert.deepEqual(treeOf([{ pid: 10, created: 50n }], list), []);
    // Creation time not known yet: the PID matches only while its parent is this script.
    assert.deepEqual(treeOf([{ pid: 20, ppid: 1, created: null }], list), []);
    assert.deepEqual(treeOf([{ pid: 20, ppid: 777, created: null }], list).map((p) => p.pid), [20]);
  });

  test('FILETIME conversion', () => {
    assert.equal(fileTime(0), 116_444_736_000_000_000n);
  });
});

// Stubs with a grandchild, like npm -> sh -> java: the root starts a server that holds the port.
// On Windows the grandchild is detached, so it is not in the root's libuv job object (which would
// kill it with the root): like Maven's JVM, which cmd.exe starts outside npm's job, it survives
// its parent unless the supervisor kills its tree. On Linux and macOS it stays in the root's
// process group, as the JVM does.
const grandchildServer = (port) =>
  `require('http').createServer((q, s) => s.end('ok')).listen(${port}, '127.0.0.1', () => console.log('grandchild listening on ${port}'));`;
const withGrandchild = (port, { exitWhenListening = false } = {}) =>
  stub(
    `const kid = require('child_process').spawn(process.execPath, ['-e', ${JSON.stringify(grandchildServer(port))}], { stdio: ['ignore', 'pipe', 'inherit'], detached: process.platform === 'win32' });` +
      `console.log('grandchild ' + kid.pid); console.log('root ' + process.pid);` +
      `kid.stdout.on('data', (d) => { process.stdout.write(d); if (${exitWhenListening}) process.exit(1); });` +
      `setInterval(() => {}, 1000);`,
  );
// A server that leaves the tree on purpose: started through a short-lived, detached middle process.
const escapee = (port, pidFile) => {
  const server = `require('fs').writeFileSync(${JSON.stringify(pidFile)}, String(process.pid)); ${grandchildServer(port)}`;
  const middle = `require('child_process').spawn(process.execPath, ['-e', ${JSON.stringify(server)}], { detached: true, stdio: 'ignore' }).unref();`;
  return stub(`require('child_process').spawn(process.execPath, ['-e', ${JSON.stringify(middle)}], { detached: true, stdio: 'ignore' }).unref(); setInterval(() => {}, 1000);`);
};
// Handles SIGTERM like Spring Boot's graceful shutdown: takes a moment, then exits 0.
const graceful = (port, delayMs) =>
  stub(
    `process.on('SIGTERM', () => { console.log('got SIGTERM'); setTimeout(() => { console.log('graceful exit'); process.exit(0); }, ${delayMs}); });` +
      `require('http').createServer((q, s) => s.end('ok')).listen(${port}, '127.0.0.1', () => console.log('listening'));`,
  );

// A process that has exited but is not reaped yet (a zombie on Linux) counts as gone.
const isAlive = (pid) => {
  try {
    process.kill(pid, 0);
  } catch (error) {
    return error.code === 'EPERM';
  }
  try {
    return !/^\d+ \(.*\) Z/.test(readFileSync(`/proc/${pid}/stat`, 'utf8'));
  } catch {
    return process.platform !== 'linux';
  }
};
async function eventually(condition, ms = 5000) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    if (await condition()) return true;
    await new Promise((done) => setTimeout(done, 100));
  }
  return condition();
}
const grandchildPids = (text) => [...text.matchAll(/grandchild (\d+)$/gm)].map((match) => Number(match[1]));
// Every stub PID in the output, for the clean-up after a failing test.
const stubPids = (text) => [...text.matchAll(/(?:grandchild|root) (\d+)$/gm)].map((match) => Number(match[1]));
async function waitFor(text, pattern, ms = 20_000) {
  assert.ok(await eventually(() => pattern.test(text()), ms), `waited for ${pattern}:\n${text()}`);
}

describe('stopping reliably', { timeout: 120_000 }, () => {
  const stacks = [];
  const leftovers = new Set();
  const dirs = [];
  after(() => {
    // Whatever a failing test left behind.
    for (const stack of stacks) stack.killAllSync();
    for (const pid of leftovers) {
      try {
        process.kill(pid, 'SIGKILL');
      } catch {
        // gone
      }
    }
    dirs.forEach((dir) => rmSync(dir, { recursive: true, force: true }));
  });
  const start = (options) => {
    const stack = startStack({ infra: quickInfra, ...fast, ...options });
    stacks.push(stack);
    return stack;
  };
  const tempDir = () => {
    const dir = mkdtempSync(join(tmpdir(), 'dev-test-'));
    dirs.push(dir);
    return dir;
  };

  test('a smoke run stops the grandchild that holds the port', async () => {
    const app = await stubApp('tree');
    app.command = withGrandchild(app.port);
    const { out, text } = capture();
    const code = await start({ apps: [app], smoke: true, timeoutMs: 20_000, out }).done;
    stubPids(text()).forEach((pid) => leftovers.add(pid));

    assert.equal(code, 0, text());
    assert.equal(await isPortInUse(app.port), false, 'the grandchild was stopped');
    for (const pid of grandchildPids(text())) assert.ok(await eventually(() => !isAlive(pid)), `grandchild ${pid}`);
  });

  test('stop() stops the grandchild too, even without the Windows process list', async () => {
    const app = await stubApp('tree');
    app.command = withGrandchild(app.port);
    const { out, text } = capture();
    // Without the list, Windows relies on taskkill /T alone.
    const stack = start({ apps: [app], skipInfra: true, out, listProcesses: async () => null, listProcessesSync: () => null });
    await waitFor(text, /Press Ctrl\+C/);
    stubPids(text()).forEach((pid) => leftovers.add(pid));

    assert.equal(await stack.stop('SIGINT'), 130);
    assert.equal(await isPortInUse(app.port), false, 'the grandchild was stopped');
  });

  test('when the root exits with an error, the grandchild it left is stopped too', async () => {
    const other = await stubApp('other');
    const app = await stubApp('tree');
    app.command = withGrandchild(app.port, { exitWhenListening: true });
    const { out, text } = capture();
    const code = await start({ apps: [app, other], skipInfra: true, timeoutMs: 20_000, out }).done;
    stubPids(text()).forEach((pid) => leftovers.add(pid));

    assert.equal(code, 1);
    assert.match(text(), /TREE stopped \(exit code 1\)/);
    assert.ok(await eventually(async () => !(await isPortInUse(app.port))), 'the orphaned grandchild was stopped');
    assert.equal(await isPortInUse(other.port), false);
  });

  test('smoke mode fails when something still answers on an app port after the stop', async () => {
    const pidFile = join(tempDir(), 'escapee.pid');
    const app = await stubApp('leaky');
    app.command = escapee(app.port, pidFile);
    const { out, text } = capture();
    const code = await start({ apps: [app], smoke: true, timeoutMs: 20_000, out }).done;
    if (existsSync(pidFile)) leftovers.add(Number(readFileSync(pidFile, 'utf8')));

    assert.equal(code, 1, text());
    assert.match(text(), new RegExp(`Port ${app.port} \\(LEAKY\\) still answers after the stop`));
    assert.match(text(), /Smoke test failed: not everything stopped/);
  });

  test('a repeated signal within a second is the same Ctrl+C: the apps still stop gracefully', { skip: process.platform === 'win32' && 'taskkill has no graceful stop' }, async () => {
    const app = await stubApp('api');
    app.command = graceful(app.port, 300);
    const { out, text } = capture();
    const stack = start({ apps: [app], skipInfra: true, out });
    await waitFor(text, /Press Ctrl\+C/);
    stack.stop('SIGINT');
    await new Promise((done) => setTimeout(done, 2));
    const code = await stack.stop('SIGINT'); // npm's forwarded copy

    assert.equal(code, 130);
    assert.match(text(), /api +\| got SIGTERM\napi +\| graceful exit/);
    assert.doesNotMatch(text(), /Killing everything now/);
  });

  test('a second Ctrl+C after a second kills at once', { skip: process.platform === 'win32' && 'taskkill has no graceful stop' }, async () => {
    const app = await stubApp('api');
    app.command = graceful(app.port, 10_000);
    const { out, text } = capture();
    const stack = start({ apps: [app], skipInfra: true, out, stopGraceMs: 30_000 });
    await waitFor(text, /Press Ctrl\+C/);
    const begun = Date.now();
    stack.stop('SIGINT');
    await waitFor(text, /got SIGTERM/);
    await new Promise((done) => setTimeout(done, 1100));
    const code = await stack.stop('SIGINT');

    assert.equal(code, 130);
    assert.match(text(), /Killing everything now/);
    assert.doesNotMatch(text(), /graceful exit/);
    assert.ok(Date.now() - begun < 5000);
  });

  test('a log file that cannot be written is dropped with a warning, and the apps run on', async () => {
    const logDir = tempDir();
    mkdirSync(join(logDir, 'one.log')); // a folder where the file should go
    const app = await stubApp('one');
    const { out, text } = capture();
    const code = await start({ apps: [app], smoke: true, timeoutMs: 20_000, logDir, out }).done;

    assert.equal(code, 0, text());
    assert.match(text(), /Can't write one\.log \(\w+\): its output is no longer logged/);
  });

  test('a log folder that cannot be created fails cleanly before anything starts', async () => {
    const file = join(tempDir(), 'a-file');
    writeFileSync(file, '');
    const app = await stubApp('one');
    const { out, text } = capture();
    const code = await start({ apps: [app], logDir: join(file, 'logs'), out }).done;

    assert.equal(code, 1);
    assert.match(text(), /Can't create the log folder .*a-file.logs \(\w+\)/);
    assert.doesNotMatch(text(), /Starting/);
  });

  test('when the output breaks (closed pipe, lost terminal), every app is stopped', async () => {
    const app = await stubApp('one');
    let failed = false;
    const out = new Writable({
      write(chunk, _encoding, callback) {
        if (!failed && String(chunk).includes('listening')) {
          failed = true;
          return callback(Object.assign(new Error('write EPIPE'), { code: 'EPIPE' }));
        }
        callback();
      },
    });
    const code = await start({ apps: [app], skipInfra: true, out }).done;

    assert.equal(code, 1);
    assert.equal(await isPortInUse(app.port), false);
  });

  for (const [mode, expected] of [
    ['throw', 1],
    ['exit', 7],
  ]) {
    test(`if the script itself ${mode === 'throw' ? 'crashes' : 'exits'}, it kills every app first`, async () => {
      const app = await stubApp('tree');
      const harness = `
        import { runCli } from ${JSON.stringify(pathToFileURL(SCRIPT).href)};
        const app = JSON.parse(process.env.STUB_APP);
        app.ready.check = (status) => status === 200;
        runCli(['--skip-infra'], { apps: [app], probeIntervalMs: 100 });
        const poll = setInterval(async () => {
          try {
            if ((await fetch(app.ready.url)).ok) {
              clearInterval(poll);
              setTimeout(() => { if (${JSON.stringify(mode)} === 'throw') throw new Error('boom'); process.exit(7); }, 300);
            }
          } catch {}
        }, 100);`;
      const result = spawnSync(process.execPath, ['--input-type=module', '-e', harness], {
        encoding: 'utf8',
        timeout: 40_000,
        env: { ...process.env, STUB_APP: JSON.stringify({ ...app, command: withGrandchild(app.port) }) },
      });
      stubPids(result.stdout).forEach((pid) => leftovers.add(pid));

      assert.equal(result.status, expected, result.stdout + result.stderr);
      if (mode === 'throw') assert.match(result.stderr, /dev: unexpected error, stopping everything: Error: boom/);
      assert.ok(await eventually(async () => !(await isPortInUse(app.port))), 'the app and its grandchild were killed');
      for (const pid of grandchildPids(result.stdout)) assert.ok(await eventually(() => !isAlive(pid)), `grandchild ${pid}`);
    });
  }
});
