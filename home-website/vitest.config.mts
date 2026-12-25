import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

import { defineConfig } from "vitest/config";

// Unit, component and accessibility tests (`npm run test -w home-website`). Components render to
// static HTML with react-dom/server; the accessibility tests load that HTML into jsdom for axe-core
// (`// @vitest-environment jsdom` in those files).
// `server-only` throws outside React's server environment. Next.js resolves it to its own copy and
// so do the tests, to the empty module it uses on the server.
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
