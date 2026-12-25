import localFont from "next/font/local";

// The design's two families (packages/design-tokens/README.md, "Fonts"), self-hosted from
// app/fonts/: the variable woff2 files of Google Fonts' Figtree and Menbere (SIL Open Font
// License 1.1, app/fonts/*-OFL.txt), as Fontsource 5.3.1 publishes them. They are committed so
// the build fetches nothing and no page ever loads a font from another site; test/font-coverage
// reads these very files
// (it takes their names from the `src` lines below).
//
// Menbere comes in two files, its Ethiopic and its Latin subset. An Amharic page sets text in
// Menbere (Ethiopic), then Menbere (Latin) for digits and punctuation, then Figtree. An English
// page sets it in Figtree, and Ethiopic characters on it (the language switch's "አማርኛ") fall back
// to Menbere (Ethiopic). Only Figtree is preloaded: an English page needs Menbere for one word.

export const figtree = localFont({
  src: "./fonts/figtree-latin-variable.woff2",
  weight: "300 900",
  style: "normal",
  display: "swap",
  variable: "--font-figtree",
  fallback: ["system-ui", "sans-serif"],
});

export const menbereEthiopic = localFont({
  src: "./fonts/menbere-ethiopic-variable.woff2",
  weight: "100 700",
  style: "normal",
  display: "swap",
  variable: "--font-menbere-ethiopic",
  preload: false,
  adjustFontFallback: false,
});

export const menbereLatin = localFont({
  src: "./fonts/menbere-latin-variable.woff2",
  weight: "100 700",
  style: "normal",
  display: "swap",
  variable: "--font-menbere-latin",
  preload: false,
  adjustFontFallback: false,
});
