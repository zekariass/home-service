/*
 * The two kinds of environment the website's fail-closed rules read, one helper for each, so they
 * are applied the same way everywhere (the same rules as the admin console's).
 *
 * No `import "server-only"` here: proxy.ts uses these too.
 */

/**
 * Whether this is a development build (`next dev`). `process.env.NODE_ENV` is replaced by its
 * value when Next.js compiles the app, so a normal `next build` turns this into `false` for good,
 * whatever NODE_ENV the server later runs with. Every development-only fallback checks it.
 */
export function isDevelopmentBuild(): boolean {
  return process.env.NODE_ENV === "development";
}

/**
 * A server environment variable read when the code runs, never at compile time: the name is a
 * parameter and the object is not `process.env.X`, so the bundler cannot inline it.
 */
export function runtimeVariable(name: string, env: Readonly<Record<string, string | undefined>> = process.env): string | undefined {
  return env[name];
}
