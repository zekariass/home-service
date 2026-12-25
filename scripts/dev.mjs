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
// Ctrl+C (or SIGTERM, SIGHUP) stops every app this started, with its child processes, and so does
// any app exiting with an error. The copy of Ctrl+C that npm forwards (within a second) is the same
// press; a later Ctrl+C kills at once. If this script fails or exits, its exit and crash handlers
// kill the apps first; only `kill -9` of the script itself leaves them running.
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
    url: 'http://127.0.0.1:3000',
    // "/" redirects to a language (/en or /am), and redirects don't count as an answer.
    ready: { url: 'http://127.0.0.1:3000/en', expect: 'HTTP 200', check: isOk },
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


// Windows process trees. `taskkill /T` walks the tree from a live root only, and a JVM that Maven
// or Spring Boot started can outlive its parent there. So the supervisor keeps a snapshot of each
// app's descendants (at start, when it becomes ready, and when stopping starts) and kills those
// too. A process is identified by its PID and creation time, so a reused PID is never killed.

const PROCESS_LIST =
  "Get-CimInstance Win32_Process | ForEach-Object { if ($_.CreationDate) { '{0} {1} {2}' -f $_.ProcessId, $_.ParentProcessId, $_.CreationDate.ToFileTimeUtc() } }";
const POWERSHELL = ['powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', PROCESS_LIST]];

/** `pid ppid created` lines into a map by PID. Creation times are FILETIMEs, kept as BigInt. */
export function parseProcessList(text) {
  const processes = new Map();
  for (const line of text.split(/\r?\n/)) {
    const match = /^\s*(\d+) (\d+) (\d+)\s*$/.exec(line);
    if (match) processes.set(Number(match[1]), { pid: Number(match[1]), ppid: Number(match[2]), created: BigInt(match[3]) });
  }
  return processes;
}

/** A JavaScript time as a Windows FILETIME (100 ns since 1601). */
export const fileTime = (ms) => (BigInt(Math.trunc(ms)) + 11_644_473_600_000n) * 10_000n;

/** Every process on Windows, or null if the list can't be read. */
function windowsProcesses() {
  return new Promise((done) => {
    let text = '';
    const lister = spawn(...POWERSHELL, { stdio: ['ignore', 'pipe', 'ignore'], windowsHide: true });
    const timer = setTimeout(() => lister.kill(), 20_000);
    lister.stdout.setEncoding('utf8').on('data', (chunk) => (text += chunk));
    lister.once('error', () => done(null));
    lister.once('close', (code) => {
      clearTimeout(timer);
      done(code === 0 ? parseProcessList(text) : null);
    });
  });
}

function windowsProcessesSync() {
  const result = spawnSync(...POWERSHELL, { encoding: 'utf8', timeout: 20_000, windowsHide: true });
  return result.status === 0 ? parseProcessList(result.stdout) : null;
}

/**
 * The processes in `processes` that are one of `known` (same PID and creation time) or descend
 * from one. A known process that has exited still counts as a parent, unless its PID now belongs
 * to a newer process. A known process whose creation time is not known yet (null) matches its PID
 * only while that process's parent is still `entry.ppid` (the root's parent is this script); once
 * gone, it is the parent of processes created after `entry.notBefore` (when it was spawned).
 */
export function treeOf(known, processes) {
  const children = new Map();
  for (const process of processes.values()) {
    if (process.pid === process.ppid) continue;
    if (!children.has(process.ppid)) children.set(process.ppid, []);
    children.get(process.ppid).push(process);
  }
  const found = new Map();
  const queue = [];
  for (const entry of known) {
    const live = processes.get(entry.pid);
    const same = live && (entry.created === null ? entry.ppid !== undefined && live.ppid === entry.ppid : live.created === entry.created);
    if (same) {
      found.set(live.pid, live);
      queue.push(live);
    } else if (!live) {
      // Gone: still the parent of what it started, created after it (or after it was spawned).
      const bound = entry.created ?? entry.notBefore;
      if (bound !== undefined && bound !== null) queue.push({ pid: entry.pid, created: bound });
    }
  }
  while (queue.length > 0) {
    const parent = queue.shift();
    for (const child of children.get(parent.pid) ?? []) {
      if (found.has(child.pid) || (parent.created !== null && child.created < parent.created)) continue;
      found.set(child.pid, child);
      queue.push(child);
    }
  }
  return [...found.values()];
}

const COLOURS = [36, 35, 33, 32, 34, 31];
const SIGNAL_EXIT_CODES = { SIGHUP: 129, SIGINT: 130, SIGTERM: 143 };
const sleep = (ms, signal) =>
  new Promise((done) => {
    const timer = setTimeout(done, ms);
    signal?.addEventListener('abort', () => {
      clearTimeout(timer);
      done();
    }, { once: true });
  });

/**
 * Starts the stack and supervises it. Returns `{ done, stop, killAllSync }`: `done` resolves with
 * the exit code once every child has stopped; `stop(signal)` stops them gracefully (a repeat
 * within `repeatSignalMs`, such as the copy npm forwards of the terminal's Ctrl+C, is ignored; a
 * later one kills at once); `killAllSync()` kills every child still running, synchronously, for
 * the process's exit and crash handlers. Everything is configurable, so the tests use stub apps.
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
  repeatSignalMs = 1000,
  cwd = ROOT,
  // Windows only: how to list every process (null when the list can't be read).
  listProcesses = windowsProcesses,
  listProcessesSync = windowsProcessesSync,
} = {}) {
  const windows = platform === 'win32';
  const width = Math.max('dev'.length, infra.name.length, ...apps.map((app) => app.name.length));
  const paint = (code, text) => (colour ? `\x1b[${code}m${text}\x1b[0m` : text);
  let outBroken = false;
  const write = (text) => {
    if (outBroken) return;
    try {
      out.write(text);
    } catch {
      outBroken = true;
    }
  };
  const say = (text) => {
    for (const line of text.split('\n')) write(`${paint(1, 'dev'.padEnd(width))} | ${line}\n`);
  };

  const childEnv = { ...env };
  if (colour && childEnv.FORCE_COLOR === undefined) childEnv.FORCE_COLOR = '1';
  // Non-interactive everywhere in CI mode (Expo also turns off file watching).
  if (smoke && childEnv.CI === undefined) childEnv.CI = 'true';

  const started = Date.now();
  const seconds = (since = started) => Math.round((Date.now() - since) / 1000);
  const everyone = []; // every child ever started, for killAllSync
  const children = []; // the apps
  const probes = new AbortController();
  let stopping = false;
  let forced = false;
  let signalledAt = null;
  let exitCode = 0;
  let resolveDone;
  const done = new Promise((resolveFn) => (resolveDone = resolveFn));
  const finish = () => resolveDone(exitCode);
  const running = () => everyone.filter((child) => !child.closedFlag);

  // A terminal that went away (EIO) or a closed pipe (EPIPE): stop, as for a hang-up.
  out.on?.('error', () => {
    if (outBroken) return;
    outBroken = true;
    if (exitCode === 0) exitCode = 1;
    if (!stopping) stop();
  });

  /** Adds the child's current descendants to what it is known to have started (Windows). */
  async function refreshTrees(list = children) {
    if (!windows) return;
    const processes = await listProcesses();
    if (processes === null) return;
    for (const child of list) remember(child, processes);
  }

  function remember(child, processes) {
    const root = child.known.get(child.process.pid);
    const live = processes.get(child.process.pid);
    if (root && root.created === null && live && live.ppid === root.ppid) root.created = live.created;
    for (const process of treeOf([...child.known.values()], processes)) {
      child.known.set(process.pid, { pid: process.pid, created: process.created });
    }
  }

  function taskkill(pids) {
    if (pids.length === 0) return;
    spawnSync('taskkill', ['/F', '/T', ...pids.flatMap((pid) => ['/PID', String(pid)])], { stdio: 'ignore', windowsHide: true });
  }

  /** Kills a child's whole tree: its process group on Linux and macOS, its known tree on Windows. */
  function killTree(child, signal, processes) {
    const { pid } = child.process;
    if (pid === undefined) return;
    if (windows) {
      if (processes) remember(child, processes);
      const tree = processes ? treeOf([...child.known.values()], processes).map((process) => process.pid) : [];
      // The root first, with /T for what it still has; then whatever survived it.
      taskkill(child.exit === null ? [pid] : []);
      taskkill(tree.filter((other) => other !== pid));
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

  /** Synchronous last resort, for the exit and crash handlers. */
  let killedSync = false;
  function killAllSync() {
    if (killedSync) return;
    killedSync = true;
    const left = running();
    if (left.length === 0) return;
    const processes = windows ? listProcessesSync() : null;
    for (const child of left) killTree(child, 'SIGKILL', processes);
  }

  function printTail(child) {
    say(`---- last ${child.tail.length} lines of ${child.step.name} ----`);
    for (const line of child.tail) write(`${child.prefix} | ${line}\n`);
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
      // On Windows detached would open a console window; the tree is killed with taskkill instead.
      detached: !windows,
      windowsHide: true,
    });
    const child = {
      step,
      process: proc,
      prefix: paint(COLOURS[index % COLOURS.length], step.name.padEnd(width)),
      tail: [],
      exit: null, // set when the root process exits
      closedFlag: false, // set when its output closed: every process holding it has exited
      ready: false,
      startedAt: Date.now(),
      known: new Map(proc.pid === undefined ? [] : [[proc.pid, { pid: proc.pid, ppid: process.pid, created: null, notBefore: fileTime(Date.now() - 2000) }]]),
      log: null,
    };
    everyone.push(child);
    if (logDir) {
      const log = createWriteStream(join(logDir, `${step.name}.log`));
      log.on('error', (error) => {
        if (child.log !== log) return;
        child.log = null;
        say(`Can't write ${step.name}.log (${error.code ?? error.message}): its output is no longer logged.`);
      });
      child.log = log;
    }
    const onLine = (line) => {
      write(`${child.prefix} | ${line}\n`);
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
    child.exited = new Promise((exited) => {
      proc.once('exit', (code, signal) => {
        child.exit ??= { code, signal };
        exited();
      });
      proc.once('error', (error) => {
        onLine(`could not start: ${error.message}`);
        child.exit ??= { code: null, signal: 'error' };
        exited();
      });
    });
    child.closed = new Promise((closed) => {
      const finishChild = () => {
        if (child.closedFlag) return;
        for (const splitter of splitters) splitter.end();
        child.closedFlag = true;
        child.log?.end();
        closed();
      };
      proc.once('close', (code, signal) => {
        child.exit ??= { code, signal };
        finishChild();
      });
      proc.once('error', finishChild);
    });
    return child;
  }

  /** Stops every child: a signal first (Linux, macOS), then a kill after the grace period. */
  async function stopAll() {
    stopping = true;
    probes.abort();
    const left = running();
    if (left.length > 0) say(`Stopping ${left.map((child) => child.step.name).join(', ')}...`);
    const all = Promise.all(everyone.map((child) => child.closed));
    const processes = windows ? await listProcesses() : null;
    for (const child of left) killTree(child, 'SIGTERM', processes);
    const timedOut = await Promise.race([all.then(() => false), sleep(stopGraceMs).then(() => true)]);
    if (timedOut || forced) {
      const stuck = running();
      if (stuck.length > 0) say(`Killing ${stuck.map((child) => child.step.name).join(', ')}, which did not stop in time.`);
      const again = windows && stuck.length > 0 ? await listProcesses() : null;
      for (const child of stuck) killTree(child, 'SIGKILL', again);
      await Promise.race([all, sleep(10_000)]);
    }
    for (const child of running()) say(`${child.step.name} (pid ${child.process.pid}) may still be running.`);
  }

  function stopThen(after = finish) {
    stopAll()
      .then(after)
      .catch((error) => {
        exitCode = 1;
        say(`Could not stop everything: ${error?.stack ?? error}`);
        killAllSync();
        finish();
      });
  }

  function fail(message, culprits) {
    if (stopping) return;
    exitCode = 1;
    say(message);
    for (const child of culprits) printTail(child);
    stopThen();
  }

  function stop(signal) {
    const now = Date.now();
    if (signal && exitCode === 0) exitCode = SIGNAL_EXIT_CODES[signal] ?? 1;
    if (stopping) {
      // npm forwards the terminal's Ctrl+C, which the script also gets itself: one press, two signals.
      if (signalledAt !== null && now - signalledAt < repeatSignalMs) return done;
      if (signalledAt === null && signal) {
        signalledAt = now; // the first signal during a stop the script began itself
        return done;
      }
      forced = true;
      say('Killing everything now.');
      const processes = windows ? listProcessesSync() : null;
      for (const child of running()) killTree(child, 'SIGKILL', processes);
      return done;
    }
    signalledAt = now;
    say('Stopping (press Ctrl+C again to kill everything at once).');
    stopping = true;
    stopThen();
    return done;
  }

  async function waitUntilReady(child, deadline) {
    const { ready } = child.step;
    let last = 'no answer yet';
    while (!stopping && child.exit === null) {
      if (Date.now() > deadline) return { ok: false, detail: last };
      const remaining = Number.isFinite(deadline) ? deadline - Date.now() : 30_000;
      const result = await probe(ready, { signal: probes.signal, timeoutMs: Math.min(30_000, Math.max(1000, remaining)) });
      if (result.ok) return result;
      last = result.detail;
      child.lastProbe = last;
      await sleep(probeIntervalMs, probes.signal);
    }
    return { ok: false, detail: last };
  }

  /** In smoke mode: nothing may survive the stop, and no app port may still answer. */
  async function checkStopped() {
    const left = running().map((child) => child.step.name);
    const open = [];
    await Promise.all(
      apps.map(async (app) => {
        if (app.port !== undefined && (await isPortInUse(app.port))) open.push(app);
      }),
    );
    if (left.length > 0) say(`Still running after the stop: ${left.join(', ')}.`);
    for (const app of open) say(`Port ${app.port} (${app.title}) still answers after the stop.`);
    return left.length === 0 && open.length === 0;
  }

  const PRESS_CTRL_C = 'Press Ctrl+C to stop the apps. The local services keep running (npm run infra:down stops them).';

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
      await step.closed;
      if (stopping) return;
      if (step.exit.code !== 0) {
        exitCode = 1;
        say(`The local services did not start (${describeExit(step.exit)}). Is Docker running?`);
        printTail(step);
        return finish();
      }
    }

    say(`Starting ${apps.map((app) => app.title).join(', ')}...`);
    apps.forEach((app, index) => children.push(launch(app, index)));
    refreshTrees().catch(() => {});
    for (const child of children) {
      // React to the root's exit, not to its output closing: a grandchild can keep that open.
      child.exited
        .then(async () => {
          if (stopping) return;
          const { code } = child.exit;
          if (code !== 0) {
            fail(`${child.step.title} stopped (${describeExit(child.exit)}): stopping everything.`, [child]);
          } else if (smoke) {
            fail(`${child.step.title} exited before the smoke test finished: stopping everything.`, [child]);
          } else {
            say(`${child.step.title} exited.`);
            await child.closed;
            if (!stopping && children.every((other) => other.closedFlag)) finish();
          }
        })
        .catch((error) => fail(`Unexpected error: ${error?.stack ?? error}`, []));
    }

    // Smoke mode gives up at the deadline. Otherwise the timeout only reports who has not
    // answered yet; the probes go on, and an app that answers later is still reported.
    const deadline = smoke ? Date.now() + timeoutMs : Infinity;
    let summarised = false;
    const timer = smoke
      ? null
      : setTimeout(() => {
          if (stopping) return;
          for (const child of children.filter((other) => !other.ready && other.exit === null)) {
            say(`${child.step.title} has not answered at ${child.step.ready.url} after ${Math.round(timeoutMs / 1000)} s (last: ${child.lastProbe ?? 'no answer yet'}); still waiting.`);
          }
          say(PRESS_CTRL_C);
        }, timeoutMs);
    timer?.unref?.();

    const results = await Promise.all(
      children.map(async (child) => {
        const result = await waitUntilReady(child, deadline);
        if (result.ok) {
          child.ready = true;
          say(`${child.step.title} is ready at ${child.step.url} (after ${seconds(child.startedAt)} s).`);
          refreshTrees([child]).catch(() => {});
          if (!smoke && !stopping && !summarised && children.every((other) => other.ready)) {
            summarised = true;
            clearTimeout(timer);
            say(summary(apps));
            say(PRESS_CTRL_C);
          }
        } else if (smoke && !stopping && child.exit === null) {
          say(`${child.step.title} did not answer at ${child.step.ready.url} within ${Math.round(timeoutMs / 1000)} s (last: ${result.detail}).`);
        }
        return result.ok;
      }),
    );
    if (stopping || !smoke) return;

    if (results.every(Boolean)) {
      say(summary(apps));
      say(`Smoke test passed: every app answered after ${seconds()} s. Stopping everything.`);
      stopping = true;
      stopThen(async () => {
        if (!(await checkStopped())) {
          exitCode = 1;
          say('Smoke test failed: not everything stopped.');
        } else {
          say(`Stopped after ${seconds()} s.`);
        }
        finish();
      });
    } else {
      const slow = children.filter((child) => !child.ready);
      fail(`Smoke test failed: ${slow.map((child) => child.step.title).join(', ')} did not answer in time.`, children);
    }
  }

  if (logDir) {
    try {
      mkdirSync(logDir, { recursive: true });
    } catch (error) {
      exitCode = 1;
      say(`Can't create the log folder ${logDir} (${error.code ?? error.message}).`);
      finish();
      return { done, stop: () => done, killAllSync };
    }
  }
  main().catch((error) => {
    if (stopping) {
      killAllSync();
      exitCode = 1;
      return finish();
    }
    fail(`Unexpected error: ${error?.stack ?? error}`, children);
  });
  return { done, stop, killAllSync };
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

/**
 * The command line: parses `argv`, starts the stack with `overrides` on top (the tests pass stub
 * apps), and installs the signal, exit and crash handlers. Resolves with the exit code.
 *
 * The children run in their own process groups on Linux and macOS, so if this script dies they
 * keep running. Its exit and crash handlers kill them first. Nothing can handle `kill -9` of the
 * script itself: then stop the apps by hand.
 */
export function runCli(argv, overrides = {}) {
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
  const stack = startStack({ ...options, ...overrides });
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.on(signal, () => stack.stop(signal));
  process.on('exit', () => stack.killAllSync());
  const crash = (error) => {
    try {
      process.stderr.write(`dev: unexpected error, stopping everything: ${error?.stack ?? error}\n`);
    } catch {
      // nowhere to report it
    }
    stack.killAllSync();
    process.exit(1);
  };
  process.on('uncaughtException', crash);
  process.on('unhandledRejection', crash);
  return stack.done;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  runCli(process.argv.slice(2)).then((code) => process.exit(code));
}
