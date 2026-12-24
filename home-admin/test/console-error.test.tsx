import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

import ConsoleError from "@/app/(console)/error";

function serverError(digest: unknown): Error {
  return Object.assign(new Error("An error occurred in the Server Components render."), { digest });
}

describe("console error boundary", () => {
  it("shows the States page's error state with a retry button instead of Next.js's error page", () => {
    const html = renderToStaticMarkup(<ConsoleError error={serverError("3105492781")} retry={vi.fn()} />);
    expect(html).toContain('role="alert"');
    expect(html).toContain("Something went wrong");
    expect(html).toMatch(/<button type="button"[^>]*>.*Try again<\/button>/);
    expect(html).toContain("Error reference 3105492781 (share with support)");
  });

  it("never shows the error's message, and drops a digest that is not one", () => {
    for (const digest of ["<img src=x onerror=alert(1)>", "d".repeat(65), 42, undefined]) {
      const html = renderToStaticMarkup(<ConsoleError error={serverError(digest)} retry={vi.fn()} />);
      expect(html).not.toContain("Error reference");
      expect(html).not.toContain("Server Components render");
      expect(html).not.toContain("onerror");
    }
    expect(renderToStaticMarkup(<ConsoleError error="a thrown string" retry={vi.fn()} />)).not.toContain("a thrown string");
  });
});
