import { fileURLToPath } from "node:url";

import { defineConfig } from "vitest/config";

// Unit and component tests (`npm run test -w home-admin`). Components render to static HTML with
// react-dom/server in Node, so no browser environment is needed.
export default defineConfig({
  resolve: {
    alias: { "@": fileURLToPath(new URL(".", import.meta.url)) },
  },
  test: {
    include: ["test/**/*.test.{ts,tsx}"],
    environment: "node",
  },
});
