import { Figtree, Menbere } from "next/font/google";

// The design's two families (packages/design-tokens/README.md, "Fonts"), both SIL Open Font
// License 1.1 and variable, so every weight the text styles use (400, 600, 700) is included.
// next/font downloads them at build time and serves them from the app; no font file is committed.
export const figtree = Figtree({ subsets: ["latin"], variable: "--font-figtree", display: "swap" });

// Amharic text. Not preloaded: English pages need it only for the language switch's autonym.
// next/font has no metrics to build a size-adjusted fallback for Menbere, so none is generated;
// the Ethiopic stack in globals.css falls back to Noto Sans Ethiopic and the system fonts.
export const menbere = Menbere({
  subsets: ["ethiopic"],
  variable: "--font-menbere",
  display: "swap",
  preload: false,
  adjustFontFallback: false,
});
