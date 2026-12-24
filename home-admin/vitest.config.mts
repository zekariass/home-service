import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

import { defineConfig } from "vitest/config";

// Unit and component tests (`npm run test -w home-admin`). Components render to static HTML with
// react-dom/server in Node, so no browser environment is needed.
// `server-only` throws outside React's server environment. Next.js resolves it to its own copy
// (next/dist/compiled/server-only) and so do the tests, to the empty module it uses on the server:
// the tests render server modules in plain Node.
const require = createRequire(import.meta.url);
const serverOnly = require.resolve("next/dist/compiled/server-only/empty.js");

export default defineConfig({
  resolve: {
    alias: { "@": fileURLToPath(new URL(".", import.meta.url)), "server-only": serverOnly },
  },
  test: {
    include: ["test/**/*.test.{ts,tsx}"],
    environment: "node",
  },
});
