// Runs the API's Maven wrapper with the right launcher for the current OS.
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const cwd = fileURLToPath(new URL('../home-service-api/', import.meta.url));
const wrapper = process.platform === 'win32' ? '.\\mvnw.cmd' : './mvnw';
const command = [wrapper, ...process.argv.slice(2)].join(' ');
const { status } = spawnSync(command, { cwd, stdio: 'inherit', shell: true });

process.exit(status ?? 1);
