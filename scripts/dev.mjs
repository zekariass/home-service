#!/usr/bin/env node
// Starts the whole local stack with one command (H-2, Phase 0 exit criterion 1):
//
//   npm run dev                       local services, then the API, Admin, website and provider app
//   npm run dev -- --skip-infra       the apps only (the local services are already up)
//   npm run dev -- --dry-run          print what would start, start nothing
//   npm run dev -- --smoke [--timeout 15m] [--log-dir smoke-logs]
//                                     CI mode: start everything, wait until every app answers,
//                                     stop everything, exit 0 (all answered) or 1
//
// First `npm run infra:up` (docker compose up -d --wait) and its health checks. Then the four apps
// start together: none of them needs the API at start-up (Admin and the website call it per
// request, Metro bundles the provider app on request), so they don't wait for it. Each app's
// output is shown line by line behind its name, and it counts as ready once its URL answers.
// Ctrl+C (or SIGTERM) stops every app this started, and so does any app exiting with an error.
// The local services keep running: `npm run infra:down` stops them.
//
// A plain Node script, no dependency: it runs on Windows (PowerShell, Git Bash), Linux and macOS.
import { spawn, spawnSync } from 'node:child_process';
import { createWriteStream, mkdirSync } from 'node:fs';
import { connect } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..');

const MINUTE = 60_000;
export const DEFAULT_TIMEOUT_MS = 15 * MINUTE;
const TAIL_LINES = 100;

/** The API health endpoint answers 200 with `"status": "UP"` once the database and Redis are up. */
export function isHealthUp(status, body) {
  if (status !== 200) return false;
  try {
    return JSON.parse(body)?.status === 'UP';
  } catch {
    return false;
  }
}

/** Metro's own status endpoint, which the Expo dev server serves as soon as it listens. */
export function isMetroRunning(status, body) {
  return status === 200 && body.includes('packager-status:running');
}

const isOk = (status) => status === 200;

/** The local services: `docker compose up -d --wait` waits for their health checks. */
export const INFRA = { name: 'infra', title: 'Local services', npm: ['run', 'infra:up'] };

/**
 * The apps, each with the port it must find free and the URL that says it is ready. The ports are
 * fixed (an explicit --port where the app's own script has none), so a busy port fails at once
 * instead of an app moving to another port, or asking which one to use.
 */
export const APPS = [
  {
    name: 'api',
    title: 'API',
    npm: ['run', 'api'],
    port: 8080,
    url: 'http://localhost:8080',
    ready: { url: 'http://localhost:8080/actuator/health', expect: 'HTTP 200, status UP', check: isHealthUp },
  },
  {
    name: 'admin',
    title: 'Admin',
    npm: ['run', 'admin'],
    port: 3001,
    url: 'http://127.0.0.1:3001',
    ready: { url: 'http://127.0.0.1:3001/sign-in', expect: 'HTTP 200', check: isOk },
  },
  {
    name: 'website',
    title: 'Website',
    npm: ['run', 'dev', '-w', 'home-website', '--', '--port', '3000'],
    port: 3000,
    url: 'http://localhost:3000',
    ready: { url: 'http://localhost:3000/', expect: 'HTTP 200', check: isOk },
  },
  {
    // `expo start` with piped output is non-interactive: no key shortcuts and no prompts. With an
    // explicit --port it fails if the port is busy, instead of asking for another one.
    name: 'provider',
    title: 'Provider app',
    npm: ['run', 'start', '-w', 'home-provider', '--', '--port', '8081'],
    port: 8081,
    url: 'http://localhost:8081',
    ready: { url: 'http://localhost:8081/status', expect: 'HTTP 200, packager-status:running', check: isMetroRunning },
  },
];

/**
 * How to run `npm <args>`. Started through `npm run dev`, npm names its own CLI script in
 * npm_execpath, which Node runs directly on every OS. Otherwise `npm` from the PATH, which on
 * Windows is a .cmd file that only a shell can start.
 */
export function npmCommand(args, { env = process.env, platform = process.platform, execPath = process.execPath } = {}) {
  const cli = env.npm_execpath;
  if (cli && /\.c?js$/i.test(cli)) return { file: execPath, args: [cli, ...args], shell: false };
  if (platform === 'win32') return { file: 'npm.cmd', args, shell: true };
  return { file: 'npm', args, shell: false };
}

/** A step's command: its own `command`, or `npm <npm>`. */
export function commandOf(step, options) {
  return step.command ?? npmCommand(step.npm, options);
}

/** `15m`, `90s`, `500ms` or a number of seconds, in milliseconds. */
export function parseDuration(text) {
  const match = /^(\d+)(ms|s|m)?$/.exec(String(text).trim());
  if (!match) throw new Error(`not a duration: ${text} (use for example 15m, 90s or 500ms)`);
  const value = Number(match[1]);
  return value * { ms: 1, s: 1000, m: MINUTE }[match[2] ?? 's'];
}

export const USAGE = `Usage: npm run dev [-- options]

Starts the local services (npm run infra:up), then the API, Admin, website and provider app.
Ctrl+C stops the apps; the local services keep running (npm run infra:down stops them).

Options:
  --skip-infra      Don't start the local services (they are already running)
  --dry-run         Print what would start, and start nothing
  --smoke           CI mode: wait until every app answers, then stop everything; exit 0 or 1
  --timeout <time>  How long the apps have to answer, for example 15m (default 15m)
  --log-dir <dir>   Also write each app's output to <dir>/<app>.log
  --help            Show this help`;

export function parseArgs(argv) {
  const options = { dryRun: false, smoke: false, skipInfra: false, help: false, timeoutMs: DEFAULT_TIMEOUT_MS, logDir: null };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    const value = () => {
      const next = argv[++i];
      if (next === undefined || next.startsWith('--')) throw new Error(`${arg} needs a value`);
      return next;
    };
    if (arg === '--dry-run') options.dryRun = true;
    else if (arg === '--smoke') options.smoke = true;
    else if (arg === '--skip-infra') options.skipInfra = true;
    else if (arg === '--help' || arg === '-h') options.help = true;
    else if (arg === '--timeout') options.timeoutMs = parseDuration(value());
    else if (arg === '--log-dir') options.logDir = value();
    else throw new Error(`unknown option: ${arg}`);
  }
  return options;
}

/** What `--dry-run` prints. */
export function describePlan({ apps = APPS, infra = INFRA, skipInfra = false, smoke = false, timeoutMs = DEFAULT_TIMEOUT_MS } = {}, commandOptions) {
  const show = (step) => {
    const { file, args } = commandOf(step, commandOptions);
    return step.npm ? `npm ${step.npm.join(' ')}` : [file, ...args].join(' ');
  };
  const width = Math.max(...[infra, ...apps].map((step) => step.name.length));
  const lines = [`From ${ROOT}:`];
  if (skipInfra) lines.push(`  (local services not started: --skip-infra)`);
  else lines.push(`  ${infra.name.padEnd(width)}  ${show(infra)}  (waits for the services' health checks)`);
  lines.push('then together, each ready when its URL answers:');
  for (const app of apps) {
    lines.push(`  ${app.name.padEnd(width)}  ${show(app)}`);
    lines.push(`  ${''.padEnd(width)}  port ${app.port}, ready: ${app.ready.url} (${app.ready.expect})`);
  }
  const minutes = Math.round(timeoutMs / 1000) / 60;
  lines.push(
    smoke
      ? `Smoke mode: every app must answer within ${minutes} min; then everything is stopped.`
      : 'Ctrl+C stops every app; the local services keep running.',
  );
  return lines.join('\n');
}

const ANSI = /\x1b\[[0-9;?]*[ -/]*[@-~]/g;
export const stripAnsi = (text) => text.replace(ANSI, '');

/**
 * Splits a stream's chunks into lines. A line rewritten with carriage returns (a progress
 * indicator) keeps only its last version, as a terminal would show it.
 */
export function lineSplitter(onLine) {
  let pending = '';
  const emit = (line) => {
    const withoutCr = line.endsWith('\r') ? line.slice(0, -1) : line;
    onLine(withoutCr.slice(withoutCr.lastIndexOf('\r') + 1));
  };
  return {
    push(chunk) {
      pending += chunk;
      const lines = pending.split('\n');
      pending = lines.pop();
      for (const line of lines) emit(line);
    },
    end() {
      if (pending !== '') emit(pending);
      pending = '';
    },
  };
}

/** Whether something already accepts connections on the port, on IPv4 or IPv6 loopback. */
export async function isPortInUse(port, { hosts = ['127.0.0.1', '::1'], timeoutMs = 1500 } = {}) {
  const tryHost = (host) =>
    new Promise((done) => {
      const socket = connect({ port, host });
      const finish = (inUse) => {
        socket.destroy();
        done(inUse);
      };
      socket.setTimeout(timeoutMs, () => finish(false));
      socket.once('connect', () => finish(true));
      socket.once('error', () => finish(false));
    });
  return (await Promise.all(hosts.map(tryHost))).some(Boolean);
}

/** One request to a readiness URL. Redirects are not followed: they don't count as an answer. */
export async function probe(ready, { fetchImpl = fetch, timeoutMs = 30_000, signal } = {}) {
  try {
    const timeout = AbortSignal.timeout(timeoutMs);
    const response = await fetchImpl(ready.url, {
      redirect: 'manual',
      signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
    });
    const body = await response.text();
    return { ok: ready.check(response.status, body), detail: `HTTP ${response.status}` };
  } catch (error) {
    return { ok: false, detail: error?.cause?.code ?? error?.name ?? String(error) };
  }
}

const COLOURS = [36, 35, 33, 32, 34, 31];
const sleep = (ms, signal) =>
  new Promise((done) => {
    const timer = setTimeout(done, ms);
    signal?.addEventListener('abort', () => {
      clearTimeout(timer);
      done();
    }, { once: true });
  });

/**
 * Starts the stack and supervises it. Returns `{ done, stop }`: `done` resolves with the exit
 * code once every child has stopped, and `stop()` stops them (a second call kills at once).
 * Everything the real command does is configurable, so the tests run it with stub apps.
 */
export function startStack({
  apps = APPS,
  infra = INFRA,
  skipInfra = false,
  smoke = false,
  timeoutMs = DEFAULT_TIMEOUT_MS,
  logDir = null,
  out = process.stdout,
  env = process.env,
  platform = process.platform,
  colour = Boolean(out.isTTY) && !env.NO_COLOR,
  probeIntervalMs = 2000,
  stopGraceMs = 30_000,
  cwd = ROOT,
} = {}) {
  const width = Math.max('dev'.length, infra.name.length, ...apps.map((app) => app.name.length));
  const paint = (code, text) => (colour ? `\x1b[${code}m${text}\x1b[0m` : text);
  const say = (text) => {
    for (const line of text.split('\n')) out.write(`${paint(1, 'dev'.padEnd(width))} | ${line}\n`);
  };

  const childEnv = { ...env };
  if (colour && childEnv.FORCE_COLOR === undefined) childEnv.FORCE_COLOR = '1';
  // Non-interactive everywhere in CI mode (Expo also turns off file watching).
  if (smoke && childEnv.CI === undefined) childEnv.CI = 'true';

  const started = Date.now();
  const seconds = () => Math.round((Date.now() - started) / 1000);
  const children = [];
  const probes = new AbortController();
  let stopping = false;
  let forced = false;
  let exitCode = 0;
  let resolveDone;
  const done = new Promise((resolveFn) => (resolveDone = resolveFn));

  if (logDir) mkdirSync(logDir, { recursive: true });

  function killTree(child, signal) {
    const { pid } = child.process;
    if (pid === undefined) return;
    if (platform === 'win32') {
      spawnSync('taskkill', ['/pid', String(pid), '/T', '/F'], { stdio: 'ignore', windowsHide: true });
      return;
    }
    try {
      process.kill(-pid, signal); // its whole process group (spawned detached)
    } catch {
      try {
        child.process.kill(signal);
      } catch {
        // already gone
      }
    }
  }

  function printTail(child) {
    say(`---- last ${child.tail.length} lines of ${child.step.name} ----`);
    for (const line of child.tail) out.write(`${child.prefix} | ${line}\n`);
  }

  /** Spawns a step with prefixed, logged output. */
  function launch(step, index) {
    const { file, args, shell } = commandOf(step, { env });
    const proc = spawn(file, args, {
      cwd,
      env: childEnv,
      shell,
      stdio: ['ignore', 'pipe', 'pipe'],
      // Its own process group on Linux and macOS, so stopping it reaches its children too.
      // On Windows detached would open a console window; taskkill /T walks the tree instead.
      detached: platform !== 'win32',
      windowsHide: true,
    });
    const child = {
      step,
      process: proc,
      prefix: paint(COLOURS[index % COLOURS.length], step.name.padEnd(width)),
      tail: [],
      exit: null,
      ready: false,
      log: logDir ? createWriteStream(join(logDir, `${step.name}.log`)) : null,
    };
    const onLine = (line) => {
      out.write(`${child.prefix} | ${line}\n`);
      const plain = stripAnsi(line);
      child.tail.push(plain);
      if (child.tail.length > TAIL_LINES) child.tail.shift();
      child.log?.write(`${plain}\n`);
    };
    const splitters = [proc.stdout, proc.stderr].map((stream) => {
      const splitter = lineSplitter(onLine);
      stream.setEncoding('utf8');
      stream.on('data', (chunk) => splitter.push(chunk));
      return splitter;
    });
    child.closed = new Promise((closed) => {
      const finish = (code, signal) => {
        if (child.exit !== null) return;
        for (const splitter of splitters) splitter.end();
        child.exit = { code, signal };
        child.log?.end();
        closed();
      };
      proc.once('close', finish);
      proc.once('error', (error) => {
        onLine(`could not start: ${error.message}`);
        finish(null, 'error');
      });
    });
    return child;
  }

  /** Stops every child: a signal first (Linux, macOS), then a kill after the grace period. */
  async function stopAll() {
    stopping = true;
    probes.abort();
    const running = children.filter((child) => child.exit === null);
    if (running.length > 0) say(`Stopping ${running.map((child) => child.step.name).join(', ')}...`);
    const all = Promise.all(children.map((child) => child.closed));
    for (const child of running) killTree(child, 'SIGTERM');
    const timedOut = await Promise.race([all.then(() => false), sleep(stopGraceMs).then(() => true)]);
    if (timedOut || forced) {
      const left = children.filter((child) => child.exit === null);
      if (left.length > 0) say(`Killing ${left.map((child) => child.step.name).join(', ')}, which did not stop in time.`);
      for (const child of left) killTree(child, 'SIGKILL');
      await Promise.race([all, sleep(10_000)]);
    }
    for (const child of children) {
      if (child.exit === null) say(`${child.step.name} (pid ${child.process.pid}) may still be running.`);
    }
  }

  function fail(message, culprits) {
    if (stopping) return;
    exitCode = 1;
    say(message);
    for (const child of culprits) printTail(child);
    stopAll().then(finish);
  }

  function finish() {
    resolveDone(exitCode);
  }

  function stop() {
    if (stopping) {
      forced = true;
      for (const child of children) if (child.exit === null) killTree(child, 'SIGKILL');
      return done;
    }
    say('Stopping (Ctrl+C again to kill at once).');
    stopping = true;
    stopAll().then(finish);
    return done;
  }

  async function waitUntilReady(child, deadline) {
    const { ready } = child.step;
    let last = 'no answer yet';
    while (!stopping && child.exit === null) {
      if (Date.now() > deadline) return { ok: false, detail: last };
      const result = await probe(ready, { signal: probes.signal, timeoutMs: Math.min(30_000, Math.max(1000, deadline - Date.now())) });
      if (result.ok) return result;
      last = result.detail;
      await sleep(probeIntervalMs, probes.signal);
    }
    return { ok: false, detail: last };
  }

  async function main() {
    const busy = [];
    await Promise.all(
      apps.map(async (app) => {
        if (app.port !== undefined && (await isPortInUse(app.port))) busy.push(app);
      }),
    );
    if (busy.length > 0) {
      exitCode = 1;
      for (const app of busy) say(`Port ${app.port} (${app.title}) is already in use. Stop what is using it, then try again.`);
      return finish();
    }
    if (stopping) return finish();

    if (!skipInfra) {
      say(`Starting the local services (${infra.npm ? `npm ${infra.npm.join(' ')}` : infra.title})...`);
      const step = launch(infra, apps.length);
      children.push(step);
      await step.closed;
      children.length = 0;
      if (stopping) return finish();
      if (step.exit.code !== 0) {
        exitCode = 1;
        say(`The local services did not start (${describeExit(step.exit)}). Is Docker running?`);
        printTail(step);
        return finish();
      }
    }

    say(`Starting ${apps.map((app) => app.title).join(', ')}...`);
    apps.forEach((app, index) => children.push(launch(app, index)));
    for (const child of children) {
      child.closed.then(() => {
        if (stopping) return;
        const { code } = child.exit;
        if (code !== 0) {
          fail(`${child.step.title} stopped (${describeExit(child.exit)}): stopping everything.`, [child]);
        } else if (smoke) {
          fail(`${child.step.title} exited before the smoke test finished: stopping everything.`, [child]);
        } else {
          say(`${child.step.title} exited.`);
          if (children.every((other) => other.exit !== null)) finish();
        }
      });
    }

    const deadline = Date.now() + timeoutMs;
    const results = await Promise.all(
      children.map(async (child) => {
        const result = await waitUntilReady(child, deadline);
        if (result.ok) {
          child.ready = true;
          say(`${child.step.title} is ready at ${child.step.url} (after ${seconds()} s).`);
        } else if (!stopping && child.exit === null) {
          say(`${child.step.title} did not answer at ${child.step.ready.url} within ${Math.round(timeoutMs / 1000)} s (last: ${result.detail}).`);
        }
        return result.ok;
      }),
    );
    if (stopping) return;

    if (results.every(Boolean)) {
      say(summary(apps));
      if (smoke) {
        say(`Smoke test passed: every app answered after ${seconds()} s. Stopping everything.`);
        stopping = true;
        await stopAll();
        say(`Stopped after ${seconds()} s.`);
        finish();
      } else {
        say('Press Ctrl+C to stop the apps. The local services keep running (npm run infra:down stops them).');
      }
    } else if (smoke) {
      const slow = children.filter((child) => !child.ready);
      fail(`Smoke test failed: ${slow.map((child) => child.step.title).join(', ')} did not answer in time.`, children);
    }
  }

  main().catch((error) => fail(`Unexpected error: ${error?.stack ?? error}`, children));
  return { done, stop };
}

function describeExit({ code, signal }) {
  if (signal === 'error') return 'could not be started';
  return signal ? `killed by ${signal}` : `exit code ${code}`;
}

function summary(apps) {
  const width = Math.max(...apps.map((app) => app.title.length));
  return [
    'Everything is running:',
    ...apps.map((app) => `  ${app.title.padEnd(width)}  ${app.url}`),
    '  The provider app is the Expo dev server: open it in Expo Go or an emulator from the exp:// address',
    '  above, or run `npm run provider` on its own for Expo\'s key shortcuts.',
  ].join('\n');
}

function main(argv) {
  let options;
  try {
    options = parseArgs(argv);
  } catch (error) {
    console.error(`error: ${error.message}\n\n${USAGE}`);
    return Promise.resolve(2);
  }
  if (options.help) {
    console.log(USAGE);
    return Promise.resolve(0);
  }
  if (options.dryRun) {
    console.log(describePlan(options));
    return Promise.resolve(0);
  }
  const stack = startStack(options);
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.on(signal, () => stack.stop());
  return stack.done;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  main(process.argv.slice(2)).then((code) => process.exit(code));
}
